package dev.phonexr.lab;

import android.content.Context;
import android.graphics.PixelFormat;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.SystemClock;
import org.json.JSONObject;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Synthetic two-viewport fragment workload. No lens correction, tracking or stereo scene depth. */
public final class RenderProbeView extends GLSurfaceView implements GLSurfaceView.Renderer {
    private static final String VERTEX = "attribute vec2 aPos; varying vec2 uv; void main(){ uv=aPos*.5+.5; gl_Position=vec4(aPos,0.,1.); }";
    private static final String FRAGMENT =
            "precision mediump float; varying vec2 uv; uniform float uTime; uniform int uSteps;" +
            "void main(){ vec2 p=uv*2.-1.; float v=0.;" +
            "for(int i=0;i<32;i++){ if(i>=uSteps) break; float f=float(i)+1.;" +
            "p+=.025*vec2(sin(p.y*f+uTime),cos(p.x*f-uTime));" +
            "v+=sin(p.x*f*3.+uTime)*cos(p.y*f*3.-uTime)/f; }" +
            "vec3 c=.5+.5*cos(vec3(0.,2.,4.)+v*2.); gl_FragColor=vec4(c*.22,.22); }";
    private final FloatBuffer vertices = ByteBuffer.allocateDirect(8*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final int steps;
    private int program, position, timeLocation, stepsLocation, width, height;
    private long frames, submitNs;
    private volatile String renderer = "pending", version = "pending", error;

    public RenderProbeView(Context context, boolean heavy) {
        super(context);
        steps = heavy ? 32 : 4;
        vertices.put(new float[]{-1,-1, 1,-1, -1,1, 1,1}).position(0);
        setEGLContextClientVersion(2);
        setEGLConfigChooser(8,8,8,8,0,0);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        setZOrderOnTop(true);
        setRenderer(this);
        setRenderMode(RENDERMODE_CONTINUOUSLY);
    }
    private int shader(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] status = new int[1]; GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) {
            String message = GLES20.glGetShaderInfoLog(shader); GLES20.glDeleteShader(shader);
            throw new IllegalStateException(message);
        }
        return shader;
    }
    @Override public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        try {
            error = null;
            renderer = GLES20.glGetString(GLES20.GL_RENDERER);
            version = GLES20.glGetString(GLES20.GL_VERSION);
            int vertex = shader(GLES20.GL_VERTEX_SHADER, VERTEX), fragment = shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT);
            program = GLES20.glCreateProgram();
            GLES20.glAttachShader(program, vertex); GLES20.glAttachShader(program, fragment);
            GLES20.glLinkProgram(program);
            GLES20.glDeleteShader(vertex); GLES20.glDeleteShader(fragment);
            int[] linked = new int[1]; GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0);
            if (linked[0] == 0) throw new IllegalStateException(GLES20.glGetProgramInfoLog(program));
            position = GLES20.glGetAttribLocation(program, "aPos");
            timeLocation = GLES20.glGetUniformLocation(program, "uTime");
            stepsLocation = GLES20.glGetUniformLocation(program, "uSteps");
        } catch (RuntimeException failure) { error = failure.toString(); }
    }
    @Override public synchronized void onSurfaceChanged(GL10 unused, int width, int height) {
        this.width = width; this.height = height;
    }
    @Override public void onDrawFrame(GL10 unused) {
        if (error != null) return;
        long start = SystemClock.elapsedRealtimeNanos();
        int w, h; synchronized (this) { w=width; h=height; }
        if (w < 2 || h < 1) return;
        GLES20.glClearColor(0,0,0,0); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glUseProgram(program);
        GLES20.glUniform1f(timeLocation, (SystemClock.uptimeMillis() % 60000) / 1000f);
        GLES20.glUniform1i(stepsLocation, steps);
        GLES20.glEnableVertexAttribArray(position);
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, vertices);
        GLES20.glViewport(0,0,w/2,h); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);
        GLES20.glViewport(w/2,0,w-w/2,h); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);
        int glError = GLES20.glGetError();
        if (glError != GLES20.GL_NO_ERROR) { error = "GL error " + glError; return; }
        synchronized (this) { frames++; submitNs += SystemClock.elapsedRealtimeNanos()-start; }
    }
    public synchronized JSONObject snapshot(double seconds) throws Exception {
        JSONObject out = new JSONObject().put("enabled", true).put("shader_iterations", steps)
                .put("viewport_total_width", width).put("viewport_height", height).put("eye_passes", 2)
                .put("render_callbacks", frames).put("render_callback_fps", frames/seconds)
                .put("cpu_render_submit_mean_ms", frames == 0 ? JSONObject.NULL : submitNs/1e6/frames)
                .put("gl_renderer", renderer).put("gl_version", version).put("error", error == null ? JSONObject.NULL : error);
        frames = submitNs = 0;
        return out;
    }
}
