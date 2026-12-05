package com.slauncher.dual;

import android.view.Surface;

interface IShizukuLauncherService {
    String launchFullscreenApp(String launchTarget);

    String launchPair(
        String leftPackage,
        String rightPackage,
        int displayWidth,
        int displayHeight
    );

    int startMirroredApp(
        in Surface outputSurface,
        String packageName,
        int width,
        int height,
        int density
    );

    void releaseMirroredApp(int displayId);

    void resizeMirroredApp(int displayId, int width, int height, int density);

    void injectTap(int displayId, int x, int y);

    void injectSwipe(
        int displayId,
        int startX,
        int startY,
        int endX,
        int endY,
        int durationMs
    );

    void destroy();
}
