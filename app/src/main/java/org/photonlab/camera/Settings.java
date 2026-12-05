package org.photonlab.camera;
/** Main-thread controls, read by camera and GL threads. */
final class Settings {
    volatile float gainStops=3, temporal=.85f, motionThreshold=.035f, spatial=.35f;
    volatile int view=0; // enhanced, split, original
    volatile boolean mono=false;
    volatile int mode=0; // auto, hardware boost, manual
    volatile long exposureNs=33_000_000;
    volatile int iso=800, maxWidth=1280;
}
