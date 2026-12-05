package org.photonlab.camera;
/** Scalar reference for the GLSL filter. The shader performs the same operations per pixel. */
public final class FilterMath {
    private FilterMath() {}
    public static double clamp(double x, double low, double high) { return Math.max(low, Math.min(high, x)); }
    public static double smoothstep(double a, double b, double x) {
        double t=clamp((x-a)/(b-a),0,1); return t*t*(3-2*t);
    }
    public static double historyWeight(double difference, double threshold, double strength) {
        return clamp(strength,0,.98)*(1-smoothstep(threshold,2.5*threshold,difference));
    }
    public static double tone(double encoded, double stops) {
        double l=Math.pow(clamp(encoded,0,1),2.2), g=Math.pow(2,stops);
        return Math.pow(l*g/(1+l*(g-1)),1/2.2);
    }
    public static double effectiveFrames(double weight) { return (1+weight)/(1-weight); }
}
