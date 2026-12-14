package dev.phonexr.lab;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;
import androidx.camera.core.Preview;
import androidx.camera.core.SurfaceRequest;
import org.json.JSONObject;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/** Camera Preview -> external OES texture -> two calibrated meshes. No video Bitmap/readback.
 * Own EGL thread; camera surfaces live until CameraX's release callback, even after UI shutdown.
 */
public final class GpuCameraView extends TextureView implements TextureView.SurfaceTextureListener,
        Preview.SurfaceProvider {
    private static final String VERTEX = "attribute vec2 aPos; attribute vec2 aUv; uniform mat4 uTex;"
            + "varying vec2 vUv; void main(){gl_Position=vec4(aPos,0.,1.);vUv=(uTex*vec4(aUv,0.,1.)).xy;}";
    private static final String FRAGMENT = "#extension GL_OES_EGL_image_external : require\n"
            + "precision mediump float; uniform samplerExternalOES uCamera; varying vec2 vUv;"
            + "void main(){gl_FragColor=texture2D(uCamera,vUv);}";
    private final HandlerThread thread = new HandlerThread("PhoneXR-video-GL");
    private final Handler handler;
    private final Executor executor;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ViewerGeometry.Profile profile;
    private final int sensorOrientation;
    private final Runnable onFrame;
    private final Consumer<Size> onGeometry;
    private final Consumer<Exception> onError;
    private final boolean diagnostic;
    private final BiConsumer<Integer, Long> onPhase;
    private long diagnosticOriginNs, phaseChangedNs;
    private int diagnosticPhase = -1, phaseMask;
    private final Set<Input> inputs = new HashSet<>(); // GL thread only
    private Input active;
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface pbuffer = EGL14.EGL_NO_SURFACE, window = EGL14.EGL_NO_SURFACE;
    private EGLConfig config;
    private Surface output;
    private int program, posLocation, uvLocation, texLocation;
    private int outputWidth, outputHeight;
    private boolean closing, geometryDirty = true;
    private FloatBuffer[] positions;
    private FloatBuffer uv;
    private int vertexCount;
    private final float[] textureMatrix = new float[16];
    private volatile String error;
    private volatile int bufferWidth, bufferHeight, cropWidth, cropHeight, rotation;
    private volatile int cropLeft, cropTop, cropRight, cropBottom;
    private volatile long lastTextureTimestamp;
    private long rendered, drawNs, received, contextNs, acquireNs, submitNs, swapNs;

    private static final class Input {
        final SurfaceRequest request;
        final SurfaceTexture texture;
        final Surface surface;
        final int textureId;
        SurfaceRequest.TransformationInfo transform;
        long lastAcquired = Long.MIN_VALUE;
        int announcedWidth, announcedHeight;
        Input(SurfaceRequest request, int textureId) {
            this.request=request; this.textureId=textureId;
            texture=new SurfaceTexture(textureId);
            try {
                texture.setDefaultBufferSize(request.getResolution().getWidth(),request.getResolution().getHeight());
                surface=new Surface(texture);
            } catch (RuntimeException failure) { texture.release(); throw failure; }
        }
    }

    public GpuCameraView(Context context, ViewerGeometry.Profile profile, int sensorOrientation,
                         Runnable onFrame, Consumer<Size> onGeometry, Consumer<Exception> onError,
                         boolean diagnostic, BiConsumer<Integer, Long> onPhase) {
        super(context);
        this.profile=profile; this.sensorOrientation=sensorOrientation;
        this.onFrame=onFrame; this.onGeometry=onGeometry; this.onError=onError;
        this.diagnostic=diagnostic; this.onPhase=onPhase;
        thread.start(); handler=new Handler(thread.getLooper());
        executor=command -> handler.post(command);
        setOpaque(true);
        setSurfaceTextureListener(this);
        handler.post(() -> guarded(this::init));
    }

    private void guarded(Runnable action) {
        if (error != null) return;
        try { action.run(); } catch (RuntimeException failure) {
            error=failure.toString(); post(() -> onError.accept(failure));
        }
    }

    private void init() {
        display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] versions=new int[2];
        require(EGL14.eglInitialize(display,versions,0,versions,1),"eglInitialize");
        int[] attrs={EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_ALPHA_SIZE,8,
                EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT|EGL14.EGL_PBUFFER_BIT,EGL14.EGL_NONE};
        EGLConfig[] configs=new EGLConfig[1]; int[] count=new int[1];
        require(EGL14.eglChooseConfig(display,attrs,0,configs,0,1,count,0)&&count[0]>0,"eglChooseConfig");
        config=configs[0];
        context=EGL14.eglCreateContext(display,config,EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE},0);
        require(context!=EGL14.EGL_NO_CONTEXT,"eglCreateContext");
        pbuffer=EGL14.eglCreatePbufferSurface(display,config,
                new int[]{EGL14.EGL_WIDTH,1,EGL14.EGL_HEIGHT,1,EGL14.EGL_NONE},0);
        require(pbuffer!=EGL14.EGL_NO_SURFACE,"eglCreatePbufferSurface");
        makeCurrent(pbuffer);
        int vertex=shader(GLES20.GL_VERTEX_SHADER,VERTEX),fragment=shader(GLES20.GL_FRAGMENT_SHADER,FRAGMENT);
        program=GLES20.glCreateProgram(); GLES20.glAttachShader(program,vertex); GLES20.glAttachShader(program,fragment);
        GLES20.glLinkProgram(program); GLES20.glDeleteShader(vertex); GLES20.glDeleteShader(fragment);
        int[] ok=new int[1]; GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,ok,0);
        require(ok[0]!=0,"shader link: "+GLES20.glGetProgramInfoLog(program));
        posLocation=GLES20.glGetAttribLocation(program,"aPos");
        uvLocation=GLES20.glGetAttribLocation(program,"aUv"); texLocation=GLES20.glGetUniformLocation(program,"uTex");
    }

    @Override public void onSurfaceRequested(SurfaceRequest request) {
        if (closed.get() || !handler.post(() -> {
            if (closing || closed.get() || error!=null) { request.willNotProvideSurface(); return; }
            Input created = null;
            int[] ids=new int[1];
            try {
                makeCurrent(pbuffer);
                GLES20.glGenTextures(1,ids,0);
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,ids[0]);
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
                Input input=new Input(request,ids[0]); inputs.add(input); active=input; geometryDirty=true;
                created=input;
                bufferWidth=request.getResolution().getWidth(); bufferHeight=request.getResolution().getHeight();
                request.setTransformationInfoListener(executor,info -> {
                    if (input!=active || closing) return;
                    if (info.isMirroring()) { guarded(() -> { throw new IllegalStateException("Mirrored preview is unsupported for this back-camera test"); }); return; }
                    input.transform=info; geometryDirty=true;
                });
                input.texture.setOnFrameAvailableListener(t -> {
                    if (!closing && input==active) guarded(() -> draw(input));
                },handler);
                request.provideSurface(input.surface,executor,result -> releaseInput(input));
            } catch (RuntimeException failure) {
                request.willNotProvideSurface();
                if (created!=null) releaseInput(created);
                else if (ids[0]!=0) GLES20.glDeleteTextures(1,ids,0);
                guarded(() -> { throw failure; });
            }
        })) request.willNotProvideSurface();
    }

    private void releaseInput(Input input) {
        if (!inputs.remove(input)) return;
        input.request.clearTransformationInfoListener();
        input.texture.setOnFrameAvailableListener(null);
        input.surface.release(); input.texture.release();
        if (context!=EGL14.EGL_NO_CONTEXT && pbuffer!=EGL14.EGL_NO_SURFACE
                && EGL14.eglMakeCurrent(display,pbuffer,pbuffer,context)) {
            GLES20.glDeleteTextures(1,new int[]{input.textureId},0);
        }
        if (active==input) { active=null; geometryDirty=true; }
        finishIfClosed();
    }

    private void draw(Input input) {
        long begin=SystemClock.elapsedRealtimeNanos();
        makeCurrent(window==EGL14.EGL_NO_SURFACE?pbuffer:window);
        long start=SystemClock.elapsedRealtimeNanos();
        input.texture.updateTexImage();
        long acquiredAt=SystemClock.elapsedRealtimeNanos();
        if (window==EGL14.EGL_NO_SURFACE || input.transform==null || outputWidth<2 || outputHeight<1) return;
        long timestamp=input.texture.getTimestamp();
        if (timestamp==input.lastAcquired) return;
        input.lastAcquired=timestamp;
        int changedPhase=-1;
        boolean drawEnabled=true;
        synchronized (this) {
            received++; contextNs+=start-begin; acquireNs+=acquiredAt-start; lastTextureTimestamp=timestamp;
            if (diagnostic) {
                if (diagnosticOriginNs==0) diagnosticOriginNs=acquiredAt;
                int next=RenderDiagnostic.phase(acquiredAt-diagnosticOriginNs);
                if (next!=diagnosticPhase) {
                    diagnosticPhase=next; phaseChangedNs=acquiredAt; changedPhase=next;
                }
                phaseMask|=1<<diagnosticPhase;
                drawEnabled=RenderDiagnostic.draws(diagnosticPhase);
            }
        }
        if (changedPhase>=0) onPhase.accept(changedPhase, acquiredAt);
        // Continue draining Preview with the same camera streams and model. No draw or EGL swap.
        if (!drawEnabled) return;
        input.texture.getTransformMatrix(textureMatrix);
        if (geometryDirty) rebuild(input);
        GLES20.glViewport(0,0,outputWidth,outputHeight);
        GLES20.glClearColor(0,0,0,1); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,input.textureId);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program,"uCamera"),0);
        GLES20.glUniformMatrix4fv(texLocation,1,false,textureMatrix,0);
        GLES20.glEnableVertexAttribArray(posLocation); GLES20.glEnableVertexAttribArray(uvLocation);
        GLES20.glVertexAttribPointer(uvLocation,2,GLES20.GL_FLOAT,false,0,uv);
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST);
        for (int eye=0;eye<2;eye++) {
            int left=eye*outputWidth/2, right=(eye+1)*outputWidth/2;
            GLES20.glScissor(left,0,right-left,outputHeight);
            GLES20.glVertexAttribPointer(posLocation,2,GLES20.GL_FLOAT,false,0,positions[eye]);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,vertexCount);
        }
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
        require(GLES20.glGetError()==GLES20.GL_NO_ERROR,"video GL draw");
        long submittedAt=SystemClock.elapsedRealtimeNanos();
        require(EGL14.eglSwapBuffers(display,window),"eglSwapBuffers");
        long swappedAt=SystemClock.elapsedRealtimeNanos();
        synchronized (this) {
            rendered++; drawNs+=swappedAt-begin;
            submitNs+=submittedAt-acquiredAt; swapNs+=swappedAt-submittedAt;
        }
        if (input.announcedWidth!=cropWidth || input.announcedHeight!=cropHeight) {
            input.announcedWidth=cropWidth; input.announcedHeight=cropHeight;
            Size size=new Size(cropWidth,cropHeight); post(() -> { if (!closed.get()) onGeometry.accept(size); });
        }
        onFrame.run(); // counts unique texture frames submitted to EGL, not physical display frames
    }

    private void rebuild(Input input) {
        Rect crop=input.transform.getCropRect(); rotation=input.transform.getRotationDegrees();
        cropLeft=crop.left; cropTop=crop.top; cropRight=crop.right; cropBottom=crop.bottom;
        cropWidth=(rotation%180==0)?crop.width():crop.height();
        cropHeight=(rotation%180==0)?crop.height():crop.width();
        vertexCount=ViewerGeometry.COLS*ViewerGeometry.ROWS*6;
        positions=new FloatBuffer[]{floats(vertexCount*2),floats(vertexCount*2)};
        uv=floats(vertexCount*2);
        ViewerGeometry[] eyes={new ViewerGeometry(outputWidth,outputHeight,cropWidth,cropHeight,0,profile),
                new ViewerGeometry(outputWidth,outputHeight,cropWidth,cropHeight,1,profile)};
        int[] corners={0,0, 0,1, 1,0, 1,0, 0,1, 1,1};
        for (int row=0;row<ViewerGeometry.ROWS;row++) for (int col=0;col<ViewerGeometry.COLS;col++) {
            for (int n=0;n<6;n++) {
                float u=(col+corners[n*2])/(float)ViewerGeometry.COLS;
                float v=(row+corners[n*2+1])/(float)ViewerGeometry.ROWS;
                float[] t=CameraUv.texturePoint(u,v,bufferWidth,bufferHeight,crop.left,crop.top,crop.right,crop.bottom,
                        rotation,sensorOrientation,input.transform.hasCameraTransform());
                uv.put(t);
                for (int eye=0;eye<2;eye++) positions[eye].put(2*eyes[eye].x(u,v)/outputWidth-1)
                        .put(1-2*eyes[eye].y(u,v)/outputHeight);
            }
        }
        uv.position(0); for (FloatBuffer p:positions) p.position(0);
        geometryDirty=false;
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture,int width,int height) {
        handler.post(() -> {
            if (closing || closed.get()) return;
            guarded(() -> {
                destroyOutput(); output=new Surface(texture);
                window=EGL14.eglCreateWindowSurface(display,config,output,new int[]{EGL14.EGL_NONE},0);
                require(window!=EGL14.EGL_NO_SURFACE,"eglCreateWindowSurface");
                outputWidth=width; outputHeight=height; geometryDirty=true;
            });
        });
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture,int width,int height) {
        handler.post(() -> { outputWidth=width;outputHeight=height;geometryDirty=true; });
    }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        if (!handler.post(() -> { destroyOutput();texture.release(); })) texture.release();
        if (!closed.get()) post(() -> onError.accept(new IllegalStateException("Video surface disappeared; restart capture")));
        return false; // release only after the EGL thread stops using this output
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) { }

    public void close() {
        if (!closed.compareAndSet(false,true)) return;
        handler.post(() -> {
            closing=true;
            for (Input i:inputs) i.texture.setOnFrameAvailableListener(null);
            destroyOutput(); finishIfClosed();
        });
    }
    private void finishIfClosed() {
        if (!closing || !inputs.isEmpty()) return;
        if (display!=EGL14.EGL_NO_DISPLAY) {
            if (pbuffer!=EGL14.EGL_NO_SURFACE && context!=EGL14.EGL_NO_CONTEXT
                    && EGL14.eglMakeCurrent(display,pbuffer,pbuffer,context)) {
                if(program!=0) GLES20.glDeleteProgram(program);
            }
            EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);
            if(pbuffer!=EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display,pbuffer);
            if(context!=EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display,context);
            EGL14.eglTerminate(display); EGL14.eglReleaseThread();
            display=EGL14.EGL_NO_DISPLAY; context=EGL14.EGL_NO_CONTEXT; pbuffer=EGL14.EGL_NO_SURFACE;
        }
        thread.quitSafely();
    }
    private void destroyOutput() {
        if (window!=EGL14.EGL_NO_SURFACE) {
            // Cleanup must also complete after context loss; failed makeCurrent must not kill the thread.
            EGL14.eglMakeCurrent(display,pbuffer,pbuffer,context);
            EGL14.eglDestroySurface(display,window); window=EGL14.EGL_NO_SURFACE;
        }
        if(output!=null) { output.release();output=null; }
    }
    private void makeCurrent(EGLSurface surface) {
        require(EGL14.eglMakeCurrent(display,surface,surface,context),"eglMakeCurrent");
    }
    private static void require(boolean condition,String message) {
        if(!condition) throw new IllegalStateException(message+" (EGL "+EGL14.eglGetError()+")");
    }
    private static int shader(int kind,String source) {
        int id=GLES20.glCreateShader(kind); GLES20.glShaderSource(id,source); GLES20.glCompileShader(id);
        int[] ok=new int[1]; GLES20.glGetShaderiv(id,GLES20.GL_COMPILE_STATUS,ok,0);
        if(ok[0]==0) { String log=GLES20.glGetShaderInfoLog(id); GLES20.glDeleteShader(id); throw new IllegalStateException(log); }
        return id;
    }
    private static FloatBuffer floats(int count) {
        return ByteBuffer.allocateDirect(count*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }
    public synchronized JSONObject snapshot(double seconds) throws Exception {
        JSONObject o=new JSONObject().put("enabled",true).put("pipeline","camera_preview_external_oes")
                .put("buffer_width",bufferWidth).put("buffer_height",bufferHeight)
                .put("upright_crop_width",cropWidth).put("upright_crop_height",cropHeight)
                .put("raw_crop_left",cropLeft).put("raw_crop_top",cropTop)
                .put("raw_crop_right",cropRight).put("raw_crop_bottom",cropBottom)
                .put("rotation_degrees",rotation).put("texture_timestamp_ns",lastTextureTimestamp)
                .put("submitted_frames",rendered).put("submitted_fps",rendered/seconds)
                .put("received_texture_frames",received).put("received_texture_fps",received/seconds)
                .put("cpu_make_current_mean_ms",received==0?JSONObject.NULL:contextNs/1e6/received)
                .put("cpu_acquire_mean_ms",received==0?JSONObject.NULL:acquireNs/1e6/received)
                .put("cpu_submit_mean_ms",rendered==0?JSONObject.NULL:submitNs/1e6/rendered)
                .put("cpu_swap_mean_ms",rendered==0?JSONObject.NULL:swapNs/1e6/rendered)
                .put("diagnostic_enabled",diagnostic)
                .put("diagnostic_phase",RenderDiagnostic.name(diagnosticPhase))
                .put("diagnostic_phase_mask",phaseMask)
                .put("diagnostic_origin_elapsed_realtime_ns",diagnosticOriginNs)
                .put("diagnostic_phase_changed_elapsed_realtime_ns",phaseChangedNs)
                .put("cpu_draw_and_swap_mean_ms",rendered==0?JSONObject.NULL:drawNs/1e6/rendered)
                .put("error",error==null?JSONObject.NULL:error);
        rendered=drawNs=received=contextNs=acquireNs=submitNs=swapNs=0; phaseMask=0; return o;
    }
}
