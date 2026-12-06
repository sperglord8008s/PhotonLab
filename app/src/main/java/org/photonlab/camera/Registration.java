package org.photonlab.camera;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Low-resolution textured block matching, robust global transform fitting.
 * Transform maps current sample coordinates to previous coordinates. */
final class Registration {
    record Match(double x,double y,double u,double v) {}
    record Fit(double[] m,int inliers,int total) {}
    static double[] identity(){return new double[]{1,0,0,0,1,0};}
    static double[] compose(double[] a,double[] b){
        return new double[]{a[0]*b[0]+a[1]*b[3],a[0]*b[1]+a[1]*b[4],a[0]*b[2]+a[1]*b[5]+a[2],
          a[3]*b[0]+a[4]*b[3],a[3]*b[1]+a[4]*b[4],a[3]*b[2]+a[4]*b[5]+a[5]};
    }
    static double[] inverse(double[] a){
        double d=a[0]*a[4]-a[1]*a[3];if(Math.abs(d)<1e-6)return identity();
        double x=a[4]/d,y=-a[1]/d,z=-a[3]/d,w=a[0]/d;
        return new double[]{x,y,-x*a[2]-y*a[5],z,w,-z*a[2]-w*a[5]};
    }
    static double error(double[] m,Match p){
        return Math.hypot(m[0]*p.x+m[1]*p.y+m[2]-p.u,m[3]*p.x+m[4]*p.y+m[5]-p.v);
    }
    static double[] least(List<Match> pts,int mode){
        if(pts.isEmpty())return null;
        if(mode==1){double x=0,y=0;for(Match p:pts){x+=p.u-p.x;y+=p.v-p.y;}return new double[]{1,0,x/pts.size(),0,1,y/pts.size()};}
        int n=mode==2?4:6;double[][] a=new double[n][n+1];
        for(Match p:pts){
            if(mode==2){add(a,new double[]{p.x,-p.y,1,0},p.u);add(a,new double[]{p.y,p.x,0,1},p.v);}
            else {add(a,new double[]{p.x,p.y,1,0,0,0},p.u);add(a,new double[]{0,0,0,p.x,p.y,1},p.v);}
        }
        for(int i=0;i<n;i++){int k=i;for(int j=i+1;j<n;j++)if(Math.abs(a[j][i])>Math.abs(a[k][i]))k=j;
            if(Math.abs(a[k][i])<1e-7)return null;double[] t=a[k];a[k]=a[i];a[i]=t;double d=a[i][i];for(int j=i;j<=n;j++)a[i][j]/=d;
            for(int j=0;j<n;j++)if(j!=i){d=a[j][i];for(int l=i;l<=n;l++)a[j][l]-=d*a[i][l];}
        }
        if(mode==2)return new double[]{a[0][n],-a[1][n],a[2][n],a[1][n],a[0][n],a[3][n]};
        double[] r=new double[6];for(int i=0;i<6;i++)r[i]=a[i][n];return r;
    }
    static void add(double[][] a,double[] r,double v){for(int i=0;i<r.length;i++){for(int j=0;j<r.length;j++)a[i][j]+=r[i]*r[j];a[i][r.length]+=r[i]*v;}}
    static boolean sane(double[] a){if(a==null)return false;for(double x:a)if(!Double.isFinite(x))return false;
        double d=a[0]*a[4]-a[1]*a[3];return d>.70&&d<1.35&&Math.abs(a[0]-1)<.23&&Math.abs(a[4]-1)<.23&&Math.abs(a[1])<.23&&Math.abs(a[3])<.23;}
    static Fit fit(List<Match> pts,int mode){
        int min=mode==1?1:mode==2?2:3;if(pts.size()<Math.max(6,min))return null;
        Random random=new Random(71);List<Match> best=new ArrayList<>();double bestError=Double.POSITIVE_INFINITY;
        for(int i=0;i<96;i++){
            List<Match> sample=new ArrayList<>();while(sample.size()<min){Match p=pts.get(random.nextInt(pts.size()));if(!sample.contains(p))sample.add(p);}
            double[] a=least(sample,mode);if(!sane(a))continue;
            List<Match> in=new ArrayList<>();double e=0;for(Match p:pts){double d=error(a,p);if(d<=1.5){in.add(p);e+=d;}}
            if(in.size()>best.size()||(in.size()==best.size()&&e<bestError)){best=in;bestError=e;}
        }
        if(best.size()<6||best.size()<pts.size()*.55)return null;
        // Require spatial spread, not a tiny cluster on a moving object.
        double minX=1e9,minY=1e9,maxX=-1e9,maxY=-1e9;
        for(Match p:best){minX=Math.min(minX,p.x);maxX=Math.max(maxX,p.x);minY=Math.min(minY,p.y);maxY=Math.max(maxY,p.y);}
        if(maxX-minX<20||maxY-minY<15)return null;
        double[] a=least(best,mode);return sane(a)?new Fit(a,best.size(),pts.size()):null;
    }
    static Fit estimate(float[] current,float[] previous,int w,int h,int mode,int radius){
        List<Match> pts=new ArrayList<>();int margin=radius+4;
        for(int y=margin;y<h-margin;y+=11)for(int x=margin;x<w-margin;x+=11){
            double mean=0,var=0;for(int j=-3;j<=3;j++)for(int i=-3;i<=3;i++){float p=current[(y+j)*w+x+i];mean+=p;var+=p*p;}
            var-=mean*mean/49;if(var<49*2.0*2.0)continue;
            double best=-2,second=-2;int bx=0,by=0;
            for(int dy=-radius;dy<=radius;dy++)for(int dx=-radius;dx<=radius;dx++){
                double s=score(current,previous,w,x,y,dx,dy,mean,var);
                if(s>best){best=s;bx=dx;by=dy;}
            }
            for(int dy=-radius;dy<=radius;dy++)for(int dx=-radius;dx<=radius;dx++)if(Math.abs(dx-bx)>1||Math.abs(dy-by)>1)second=Math.max(second,score(current,previous,w,x,y,dx,dy,mean,var));
            if(best<.64||best-second<.045||Math.abs(bx)==radius||Math.abs(by)==radius)continue;
            double fx=peak(score(current,previous,w,x,y,bx-1,by,mean,var),best,score(current,previous,w,x,y,bx+1,by,mean,var));
            double fy=peak(score(current,previous,w,x,y,bx,by-1,mean,var),best,score(current,previous,w,x,y,bx,by+1,mean,var));
            pts.add(new Match(x+.5-w/2.0,y+.5-h/2.0,x+.5+bx+fx-w/2.0,y+.5+by+fy-h/2.0));
        }
        return fit(pts,mode);
    }
    static double peak(double a,double b,double c){double d=a-2*b+c;return d<-.00001?Math.max(-.5,Math.min(.5,.5*(a-c)/d)):0;}
    static double score(float[] a,float[] b,int w,int x,int y,int dx,int dy,double mean,double var){
        double s=0,s2=0,c=0;for(int j=-3;j<=3;j++)for(int i=-3;i<=3;i++){float p=a[(y+j)*w+x+i],q=b[(y+j+dy)*w+x+i+dx];s+=q;s2+=q*q;c+=p*q;}
        double v=s2-s*s/49;return v<49*2.0*2.0?-2:(c-mean*s/49)/Math.sqrt(var*v);
    }
    // Pixel-space transform around image centre to UV transform around centre.
    static double[] normalized(double[] a,int w,int h){return new double[]{a[0],a[1]*h/w,a[2]/w,a[3]*w/h,a[4],a[5]/h};}
    /** Leaky inverse camera path. Bound the correction to the available crop. */
    static double[] stabilize(double[] old,double[] motion,double retention,double crop){
        double[] desired=compose(inverse(motion),old),id=identity();
        for(int i=0;i<6;i++)desired[i]=id[i]+retention*(desired[i]-id[i]);
        double lo=0,hi=1;for(int j=0;j<18;j++){double t=(lo+hi)*.5;boolean inside=true;
            for(double x:new double[]{-.5*(1-crop),.5*(1-crop)})for(double y:new double[]{-.5*(1-crop),.5*(1-crop)}){
                double u=x+t*((desired[0]-1)*x+desired[1]*y+desired[2]);
                double v=y+t*(desired[3]*x+(desired[4]-1)*y+desired[5]);if(Math.abs(u)>.49999||Math.abs(v)>.49999)inside=false;
            }if(inside)lo=t;else hi=t;
        }
        for(int i=0;i<6;i++)desired[i]=id[i]+lo*(desired[i]-id[i]);return desired;
    }
}
