package dev.phonexr.lab;

/** Targets share the upright 2D coordinate system of the hand landmarks. */
final class PinchScene {
    static final float BUTTON_X = .38f, BUTTON_Y = .34f, BUTTON_W = .09f, BUTTON_H = .06f;
    static final float BLOCK_RADIUS = .075f;
    float blockX = .58f, blockY = .58f;
    int owner = -1, presses;
    private final boolean[] armed = new boolean[2];
    private float offsetX, offsetY;

    void lost(int hand) {
        armed[hand] = false;
        if (owner == hand) owner = -1;
    }

    void update(int hand, float x, float y, boolean pinched) {
        update(hand, x, y, pinched, BLOCK_RADIUS, BLOCK_RADIUS);
    }

    void update(int hand, float x, float y, boolean pinched, float radiusX, float radiusY) {
        if (!Float.isFinite(x) || !Float.isFinite(y)) { lost(hand); return; }
        if (!pinched) {
            armed[hand] = true;
            if (owner == hand) owner = -1;
            return;
        }
        boolean began = armed[hand];
        armed[hand] = false;
        if (owner == hand) {
            blockX = clamp(x + offsetX);
            blockY = clamp(y + offsetY);
        } else if (began && owner < 0) {
            // Block is painted above the button, so it also receives the hit first.
            if (Math.abs(x-blockX) <= radiusX && Math.abs(y-blockY) <= radiusY) {
                owner = hand;
                offsetX = blockX-x;
                offsetY = blockY-y;
            } else if (Math.abs(x-BUTTON_X) <= BUTTON_W && Math.abs(y-BUTTON_Y) <= BUTTON_H) {
                presses++;
            }
        }
    }

    private static float clamp(float value) {
        return Math.max(BLOCK_RADIUS, Math.min(1f-BLOCK_RADIUS, value));
    }
}
