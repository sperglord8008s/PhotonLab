package org.photonlab.camera;
import java.util.*;
public class RegistrationTest {
    static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    static void near(double a,double b,double tol,String m){check(Math.abs(a-b)<tol,m+" "+a+" != "+b);}
    public static void main(String[] args){
        for(int mode=1;mode<=3;mode++){
            double[] expected=mode==1?new double[]{1,0,3,0,1,-2}:mode==2?new double[]{1.01,-.025,3,.025,1.01,-2}:new double[]{1.02,.035,3,-.02,.98,-2};
            List<Registration.Match> pts=new ArrayList<>();Random rng=new Random(3);
            for(int y=-30;y<=30;y+=10)for(int x=-40;x<=40;x+=10){
                double u=expected[0]*x+expected[1]*y+expected[2],v=expected[3]*x+expected[4]*y+expected[5];
                if(rng.nextDouble()<.25){u+=12;v-=15;}pts.add(new Registration.Match(x,y,u,v));
            }
            var fit=Registration.fit(pts,mode);check(fit!=null,"fit mode "+mode);for(int i=0;i<6;i++)near(fit.m()[i],expected[i],.001,"transform coefficient");
            double[] id=Registration.compose(expected,Registration.inverse(expected));for(int i=0;i<6;i++)near(id[i],Registration.identity()[i],1e-7,"inverse");
        }
        int w=128,h=96;float[] old=new float[w*h],cur=new float[w*h];Random rng=new Random(9);
        for(int i=0;i<old.length;i++)old[i]=40+rng.nextFloat()*130;
        for(int y=0;y<h;y++)for(int x=0;x<w;x++)if(x+3<w&&y>=2)cur[y*w+x]=old[(y-2)*w+x+3]+(rng.nextFloat()-.5f)*8;
        var f=Registration.estimate(cur,old,w,h,2,6);check(f!=null,"image match");near(f.m()[2],3,.2,"image dx");near(f.m()[5],-2,.2,"image dy");
        check(Registration.estimate(new float[w*h],new float[w*h],w,h,2,6)==null,"reject untextured");
        double[] d=Registration.identity();for(int k=0;k<50;k++)d=Registration.stabilize(d,new double[]{1,.02,.04,-.02,1,-.02},.95,.15);
        for(double x:new double[]{-.425,.425})for(double y:new double[]{-.425,.425}){check(Math.abs(d[0]*x+d[1]*y+d[2])<=.5,"crop x");check(Math.abs(d[3]*x+d[4]*y+d[5])<=.5,"crop y");}
        System.out.println("PASS: translation, similarity, affine, outlier rejection, image alignment, inverse and EIS crop bounds");
    }
}
