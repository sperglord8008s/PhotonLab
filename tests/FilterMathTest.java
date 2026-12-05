import org.photonlab.camera.FilterMath;
public class FilterMathTest {
    static void check(boolean b, String msg) { if(!b) throw new AssertionError(msg); }
    public static void main(String[] args) {
        for(int s=0;s<=10;s++) {
            double prev=-1;
            for(int i=0;i<=1000;i++) {
                double x=i/1000.0, y=FilterMath.tone(x,s);
                check(y>=prev && y>=0 && y<=1,"tone monotonic and bounded");
                if(s==0) check(Math.abs(y-x)<1e-10,"zero gain identity");
                check(y+1e-10>=x,"gain does not darken"); prev=y;
            }
        }
        check(FilterMath.tone(0,8)==0,"black stays black");
        check(FilterMath.historyWeight(.2,.03,.9)==0,"motion discards history");
        check(Math.abs(FilterMath.historyWeight(0,.03,.9)-.9)<1e-10,"static history");
        check(FilterMath.historyWeight(.05,.03,.9)<.9,"partial motion");
        check(Math.abs(FilterMath.effectiveFrames(.9)-19)<1e-8,"IIR equivalent frames");
        System.out.println("PASS: tone curve, motion rejection, effective frame count");
    }
}
