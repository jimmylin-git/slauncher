package com.slauncher.dual;

import android.view.Surface;

interface IShizukuLauncherService {
    String launchFullscreenApp(String launchTarget);

    int startMirroredApp(
        in Surface outputSurface,
        String packageName,
        int width,
        int height,
        int density
    );

    void releaseMirroredApp(int displayId);

    void resizeMirroredApp(int displayId, int width, int height, int density);

    int restartMirroredApp(
        int displayId,
        in Surface outputSurface,
        int width,
        int height,
        int density
    );

    void setMirroredSurface(int displayId, in Surface outputSurface);

    void detachMirroredSurface(int displayId);

    void recoverMirroredApps(boolean unexpectedEscape);

    boolean hasEscapedMirroredApp();

    void injectTap(int displayId, int x, int y);

    void injectSwipe(
        int displayId,
        int startX,
        int startY,
        int endX,
        int endY,
        int durationMs
    );

    void injectTouchSnapshot(
        int displayId,
        int action,
        in int[] pointerIds,
        in int[] x,
        in int[] y
    );

    void destroy();
}
