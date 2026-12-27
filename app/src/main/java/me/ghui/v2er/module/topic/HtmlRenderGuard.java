package me.ghui.v2er.module.topic;

/**
 * Tracks per-load render completion state so first-paint, timeout fallback,
 * error fallback, and onPageFinished each notify completion at most once per load.
 */
final class HtmlRenderGuard {
    private int mCurrentGeneration;
    private int mCompletedGeneration;
    private boolean mDestroyed;

    int beginLoad() {
        if (mDestroyed) {
            return -1;
        }
        mCurrentGeneration++;
        return mCurrentGeneration;
    }

    int currentGeneration() {
        return mCurrentGeneration;
    }

    boolean markCompleted(int generation) {
        if (mDestroyed || generation <= 0 || generation != mCurrentGeneration
                || mCompletedGeneration == generation) {
            return false;
        }
        mCompletedGeneration = generation;
        return true;
    }

    boolean isCompleted(int generation) {
        return generation > 0 && mCompletedGeneration == generation;
    }

    void destroy() {
        mDestroyed = true;
    }

    boolean isDestroyed() {
        return mDestroyed;
    }
}
