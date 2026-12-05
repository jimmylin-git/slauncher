package com.slauncher.dual;

interface IShizukuLauncherService {
    String launchPair(
        String leftPackage,
        String rightPackage,
        int displayWidth,
        int displayHeight
    );

    void destroy();
}
