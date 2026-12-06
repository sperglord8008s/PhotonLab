package org.photonlab.camera;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import java.nio.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;
import static android.opengl.GLES30.*;

final class PreviewRenderer implements GLSurfaceView.Renderer {
    interface Listener { void ready(SurfaceTexture texture); void error(String msg); void snapshot(Bitmap bitmap); }
    record Format(int w,int h,int sensor,boolean front,long generation) {}
    final Settings settings; final GLSurfaceView view; final Listener listener;
    final AtomicBoolean pending=new AtomicBoolean(),reset=new AtomicBoolean(true),snapshot=new AtomicBoolean();
    volatile Format format=new Format(1280,720,90,false,-1);
    volatile int displayDegrees=0;
    volatile SurfaceTexture cameraTexture; int oes,copyProgram,filterProgram,displayProgram,vao,vbo;
    int raw,rawFbo; final int[] history=new int[2],fbo=new int[2];
    int w=0,h=0,screenW=0,screenH=0,index=0,frame=0; long generation=-2;
    boolean valid=false,rawValid=false,halfFloat=false,failed=false;
    final float[] matrix=new float[16];
    int analysisTexture,analysisFbo,aw,ah;
    ByteBuffer analysisBytes;
    float[] analysisCurrent,analysisPrevious;
    boolean havePrevious=false;
    double[] displayWarp=Registration.identity();
    volatile String registrationStatus="Registration off";
    void resetRegistration(){havePrevious=false;displayWarp=Registration.identity();registrationStatus="Registration reset";}
    void allocateAnalysis(){
        if(analysisTexture!=0)glDeleteTextures(1,new int[]{analysisTexture},0);
        if(analysisFbo!=0)glDeleteFramebuffers(1,new int[]{analysisFbo},0);
        aw=Math.max(16,Math.round(128f*w/Math.max(w,h)));
        ah=Math.max(16,Math.round(128f*h/Math.max(w,h)));
        analysisTexture=texture(GL_TEXTURE_2D);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,aw,ah,0,GL_RGBA,GL_UNSIGNED_BYTE,null);
        analysisFbo=attach(analysisTexture);
        if(analysisFbo==0)throw new IllegalStateException("Registration framebuffer incomplete");
        analysisBytes=ByteBuffer.allocateDirect(aw*ah*4);
        analysisCurrent=new float[aw*ah];analysisPrevious=new float[aw*ah];resetRegistration();
    }
    Registration.Fit estimate(int mode){
        glBindFramebuffer(GL_READ_FRAMEBUFFER,rawFbo);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,analysisFbo);
        glBlitFramebuffer(0,0,w,h,0,0,aw,ah,GL_COLOR_BUFFER_BIT,GL_LINEAR);
        glBindFramebuffer(GL_FRAMEBUFFER,analysisFbo);
        analysisBytes.position(0);glReadPixels(0,0,aw,ah,GL_RGBA,GL_UNSIGNED_BYTE,analysisBytes);
        for(int i=0;i<analysisCurrent.length;i++){int k=i*4;analysisCurrent[i]=.2126f*(analysisBytes.get(k)&255)+.7152f*(analysisBytes.get(k+1)&255)+.0722f*(analysisBytes.get(k+2)&255);}
        Registration.Fit f=havePrevious?Registration.estimate(analysisCurrent,analysisPrevious,aw,ah,mode,settings.searchRadius):null;
        float[] tmp=analysisPrevious;analysisPrevious=analysisCurrent;analysisCurrent=tmp;havePrevious=true;return f;
    }
    static void warpUniform(int p,String x,String y,double[] m){
        glUniform3f(glGetUniformLocation(p,x),(float)m[0],(float)m[1],(float)m[2]);
        glUniform3f(glGetUniformLocation(p,y),(float)m[3],(float)m[4],(float)m[5]);
    }
    PreviewRenderer(Settings s,GLSurfaceView v,Listener l){settings=s;view=v;listener=l;}
    static final String VERT="""
        #version 300 es
        layout(location=0) in vec2 pos;
        out vec2 uv;
        void main(){uv=pos*.5+.5;gl_Position=vec4(pos,0.,1.);}
        """;
    static final String COPY="""
        #version 300 es
        #extension GL_OES_EGL_image_external_essl3 : require
        precision highp float;
        in vec2 uv;out vec4 color;
        uniform samplerExternalOES camera;uniform mat4 transform;
        void main(){color=vec4(texture(camera,(transform*vec4(uv,0.,1.)).xy).rgb,1.);}
        """;
    static final String FILTER="""
        #version 300 es
        precision highp float;
        in vec2 uv;out vec4 color;
        uniform sampler2D current,previous;
        uniform vec2 pixel;
        uniform vec3 historyX,historyY;
        uniform float temporal,threshold,spatial,valid,dither,frame;
        float lum(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}
        float distanceRGB(vec3 a,vec3 b){vec3 d=abs(a-b);return max(abs(lum(a)-lum(b)),.55*max(d.r,max(d.g,d.b)));}
        void main(){
          vec3 c=texture(current,uv).rgb;vec3 sum=c;float total=1.;
          vec2 offsets[4]=vec2[4](vec2(1.,0.),vec2(-1.,0.),vec2(0.,1.),vec2(0.,-1.));
          for(int i=0;i<4;i++){vec3 n=texture(current,uv+offsets[i]*pixel).rgb;float q=distanceRGB(c,n)/max(threshold,.003);float weight=exp(-q*q)*spatial;sum+=weight*n;total+=weight;}
          c=sum/total;
          vec3 centered=vec3(uv-.5,1.);
          vec2 prevUV=vec2(dot(historyX,centered),dot(historyY,centered))+.5;
          float inside=all(greaterThanEqual(prevUV,vec2(0.)))&&all(lessThanEqual(prevUV,vec2(1.)))?1.:0.;
          vec3 p=texture(previous,clamp(prevUV,0.,1.)).rgb;
          float delta=distanceRGB(c,p);
          float retain=inside*valid*temporal*(1.-smoothstep(threshold,threshold*2.5,delta));
          vec3 result=mix(c,p,retain);
          float noise=fract(sin(dot(gl_FragCoord.xy,vec2(12.9898,78.233))+frame*.75487766)*43758.5453)-.5;
          // Dither the 8-bit history to avoid quantisation lock at high retention.
          color=vec4(clamp(result+noise*dither,0.,1.),1.);
        }
        """;
    static final String DISPLAY="""
        #version 300 es
        precision highp float;
        in vec2 uv;out vec4 color;
        uniform sampler2D raw,filtered;
        uniform vec2 scale;
        uniform vec3 eisX,eisY;
        uniform float crop;
        uniform float gain,mono;
        uniform int rotation,mirror,mode;
        void main(){
          vec2 p=(uv-.5)/scale+.5;
          if(any(lessThan(p,vec2(0.)))||any(greaterThan(p,vec2(1.)))){color=vec4(0.,0.,0.,1.);return;}
          vec2 q=p;if(mirror==1)q.x=1.-q.x;
          if(rotation==90)q=vec2(1.-q.y,q.x);
          else if(rotation==180)q=1.-q;
          else if(rotation==270)q=vec2(q.y,1.-q.x);
          vec3 samplePoint=vec3((q-.5)*(1.-crop),1.);
          q=vec2(dot(eisX,samplePoint),dot(eisY,samplePoint))+.5;
          if(any(lessThan(q,vec2(0.)))||any(greaterThan(q,vec2(1.)))){color=vec4(0.,0.,0.,1.);return;}
          vec3 original=texture(raw,q).rgb;
          if(mode==2||(mode==1&&p.x<.5)){color=vec4(original,1.);return;}
          if(mode==1&&abs(p.x-.5)<.002){color=vec4(.8,.8,.8,1.);return;}
          vec3 c=texture(filtered,q).rgb;
          if(mono>.5)c=vec3(dot(c,vec3(.2126,.7152,.0722)));
          vec3 l=pow(max(c,vec3(0.)),vec3(2.2));
          vec3 enhanced=pow(l*gain/(1.+l*(gain-1.)),vec3(1./2.2));
          color=vec4(clamp(enhanced,0.,1.),1.);
        }
        """;
    static int shader(int type,String code){int s=glCreateShader(type);glShaderSource(s,code);glCompileShader(s);int[] ok={0};glGetShaderiv(s,GL_COMPILE_STATUS,ok,0);if(ok[0]==0){String log=glGetShaderInfoLog(s);glDeleteShader(s);throw new IllegalStateException(log);}return s;}
    static int program(String frag){int vs=shader(GL_VERTEX_SHADER,VERT),fs=shader(GL_FRAGMENT_SHADER,frag);int p=glCreateProgram();glAttachShader(p,vs);glAttachShader(p,fs);glLinkProgram(p);int[] ok={0};glGetProgramiv(p,GL_LINK_STATUS,ok,0);glDeleteShader(vs);glDeleteShader(fs);if(ok[0]==0)throw new IllegalStateException(glGetProgramInfoLog(p));return p;}
    static int texture(int target){int[] n={0};glGenTextures(1,n,0);glBindTexture(target,n[0]);glTexParameteri(target,GL_TEXTURE_MIN_FILTER,GL_LINEAR);glTexParameteri(target,GL_TEXTURE_MAG_FILTER,GL_LINEAR);glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);return n[0];}
    @Override public void onSurfaceCreated(GL10 unused,EGLConfig config){
        failed=false;w=0;h=0;valid=false;rawValid=false;generation=-2;pending.set(false);
        // Context may have been lost. Names from the previous context are invalid.
        raw=rawFbo=analysisTexture=analysisFbo=0;history[0]=history[1]=fbo[0]=fbo[1]=0;resetRegistration();
        try{
            copyProgram=program(COPY);filterProgram=program(FILTER);displayProgram=program(DISPLAY);
            int[] ids={0};glGenVertexArrays(1,ids,0);vao=ids[0];glBindVertexArray(vao);
            glGenBuffers(1,ids,0);vbo=ids[0];glBindBuffer(GL_ARRAY_BUFFER,vbo);
            FloatBuffer vertices=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();vertices.put(new float[]{-1,-1,1,-1,-1,1,1,1}).position(0);
            glBufferData(GL_ARRAY_BUFFER,32,vertices,GL_STATIC_DRAW);glEnableVertexAttribArray(0);glVertexAttribPointer(0,2,GL_FLOAT,false,8,0);
            glDisable(GL_DEPTH_TEST);glDisable(GL_BLEND);
            oes=texture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES);
            SurfaceTexture old=cameraTexture;cameraTexture=new SurfaceTexture(oes);
            cameraTexture.setOnFrameAvailableListener(t->{if(t==cameraTexture){pending.set(true);view.requestRender();}});
            listener.ready(cameraTexture);if(old!=null)old.release();
        }catch(Exception e){failed=true;listener.error("GL initialisation failed: "+e.getMessage());}
    }
    @Override public void onSurfaceChanged(GL10 unused,int width,int height){screenW=width;screenH=height;}
    void setFormat(Format f){format=f;reset.set(true);view.requestRender();}
    void resetHistory(){reset.set(true);view.requestRender();}
    void takeSnapshot(){snapshot.set(true);view.requestRender();}
    int allocate(int internal,int type){int t=texture(GL_TEXTURE_2D);glTexImage2D(GL_TEXTURE_2D,0,internal,w,h,0,GL_RGBA,type,null);return t;}
    int attach(int t){int[] n={0};glGenFramebuffers(1,n,0);glBindFramebuffer(GL_FRAMEBUFFER,n[0]);glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,t,0);if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE){glDeleteFramebuffers(1,n,0);return 0;}return n[0];}
    void freeTargets(){glDeleteTextures(1,new int[]{raw},0);glDeleteFramebuffers(1,new int[]{rawFbo},0);glDeleteTextures(2,history,0);glDeleteFramebuffers(2,fbo,0);raw=rawFbo=0;history[0]=history[1]=fbo[0]=fbo[1]=0;}
    void allocateTargets(int width,int height){
        freeTargets();w=width;h=height;raw=allocate(GL_RGBA8,GL_UNSIGNED_BYTE);rawFbo=attach(raw);if(rawFbo==0)throw new IllegalStateException("Raw framebuffer incomplete");
        String ext=glGetString(GL_EXTENSIONS);halfFloat=ext!=null&&(ext.contains("GL_EXT_color_buffer_half_float")||ext.contains("GL_EXT_color_buffer_float"));
        for(int i=0;i<2;i++){history[i]=allocate(halfFloat?GL_RGBA16F:GL_RGBA8,halfFloat?GL_HALF_FLOAT:GL_UNSIGNED_BYTE);fbo[i]=attach(history[i]);}
        if((fbo[0]==0||fbo[1]==0)&&halfFloat){glDeleteTextures(2,history,0);glDeleteFramebuffers(2,fbo,0);halfFloat=false;for(int i=0;i<2;i++){history[i]=allocate(GL_RGBA8,GL_UNSIGNED_BYTE);fbo[i]=attach(history[i]);}}
        if(fbo[0]==0||fbo[1]==0)throw new IllegalStateException("History framebuffer incomplete");
        // Initialise both history targets so even an invalid history sample is defined.
        for(int target:fbo){glBindFramebuffer(GL_FRAMEBUFFER,target);glClearColor(0,0,0,1);glClear(GL_COLOR_BUFFER_BIT);}
        allocateAnalysis();glBindFramebuffer(GL_FRAMEBUFFER,0);valid=false;rawValid=false;index=0;
    }
    static void uniform(int p,String n,float x){glUniform1f(glGetUniformLocation(p,n),x);}
    static void integer(int p,String n,int x){glUniform1i(glGetUniformLocation(p,n),x);}
    static void bind(int p,String n,int unit,int target,int t){glActiveTexture(GL_TEXTURE0+unit);glBindTexture(target,t);integer(p,n,unit);}
    void draw(){glBindVertexArray(vao);glDrawArrays(GL_TRIANGLE_STRIP,0,4);}
    @Override public void onDrawFrame(GL10 unused){
        if(failed||cameraTexture==null||screenW==0||screenH==0)return;
        try{
            Format f=format;
            if(w!=f.w()||h!=f.h())allocateTargets(f.w(),f.h());
            if(generation!=f.generation()){generation=f.generation();valid=false;rawValid=false;resetRegistration();}
            boolean clear=reset.getAndSet(false);if(clear){valid=false;resetRegistration();}
            double[] historyWarp=Registration.identity();
            boolean newFrame=pending.getAndSet(false);
            if(newFrame){cameraTexture.updateTexImage();cameraTexture.getTransformMatrix(matrix);
                glBindFramebuffer(GL_FRAMEBUFFER,rawFbo);glViewport(0,0,w,h);glUseProgram(copyProgram);bind(copyProgram,"camera",0,GLES11Ext.GL_TEXTURE_EXTERNAL_OES,oes);glUniformMatrix4fv(glGetUniformLocation(copyProgram,"transform"),1,false,matrix,0);draw();rawValid=true;
                if(settings.registration!=0||settings.softwareEis){
                    Registration.Fit fit=estimate(settings.registration==0?2:settings.registration);
                    if(fit==null){valid=false;displayWarp=Registration.identity();registrationStatus="Alignment unavailable: history rejected";}
                    else{
                        double[] motion=Registration.normalized(fit.m(),aw,ah);
                        if(settings.registration!=0)historyWarp=motion;
                        displayWarp=settings.softwareEis?Registration.stabilize(displayWarp,motion,settings.eisRetention,settings.eisCrop):Registration.identity();
                        registrationStatus="Alignment "+fit.inliers()+"/"+fit.total()+" inliers";
                    }
                }else{resetRegistration();registrationStatus="Registration off";}
            }
            if(rawValid&&(newFrame||clear||!valid)){
                int next=1-index;glBindFramebuffer(GL_FRAMEBUFFER,fbo[next]);glViewport(0,0,w,h);glUseProgram(filterProgram);
                bind(filterProgram,"current",0,GL_TEXTURE_2D,raw);bind(filterProgram,"previous",1,GL_TEXTURE_2D,history[index]);
                glUniform2f(glGetUniformLocation(filterProgram,"pixel"),1f/w,1f/h);
                warpUniform(filterProgram,"historyX","historyY",historyWarp);
                uniform(filterProgram,"temporal",settings.temporal);uniform(filterProgram,"threshold",settings.motionThreshold);uniform(filterProgram,"spatial",settings.spatial);uniform(filterProgram,"valid",valid?1:0);uniform(filterProgram,"dither",halfFloat?0:1f/255);uniform(filterProgram,"frame",frame++%4096);draw();index=next;valid=true;
            }
            glBindFramebuffer(GL_FRAMEBUFFER,0);glViewport(0,0,screenW,screenH);glClearColor(0,0,0,1);glClear(GL_COLOR_BUFFER_BIT);
            if(rawValid&&valid){
                int rotation=(f.sensor()+(f.front()?displayDegrees:-displayDegrees)+settings.rotation+720)%360;
                float aspect=(rotation==90||rotation==270)?(float)h/w:(float)w/h, screen=(float)screenW/screenH;
                float sx=Math.min(1,aspect/screen),sy=Math.min(1,screen/aspect);
                glUseProgram(displayProgram);bind(displayProgram,"raw",0,GL_TEXTURE_2D,raw);bind(displayProgram,"filtered",1,GL_TEXTURE_2D,history[index]);glUniform2f(glGetUniformLocation(displayProgram,"scale"),sx,sy);
                warpUniform(displayProgram,"eisX","eisY",settings.softwareEis?displayWarp:Registration.identity());uniform(displayProgram,"crop",settings.softwareEis?settings.eisCrop:0);
                uniform(displayProgram,"gain",(float)Math.pow(2,settings.gainStops));uniform(displayProgram,"mono",settings.mono?1:0);integer(displayProgram,"rotation",rotation);integer(displayProgram,"mirror",f.front()?1:0);integer(displayProgram,"mode",settings.view);draw();
                if(snapshot.getAndSet(false))capture();
            }else if(snapshot.getAndSet(false))listener.error("No camera frame to save yet");
        }catch(Exception e){failed=true;listener.error("GL processing failed: "+e.getMessage());}
    }
    void capture(){
        ByteBuffer b=ByteBuffer.allocateDirect(screenW*screenH*4).order(ByteOrder.nativeOrder());glReadPixels(0,0,screenW,screenH,GL_RGBA,GL_UNSIGNED_BYTE,b);int[] pixels=new int[screenW*screenH];
        for(int y=0;y<screenH;y++)for(int x=0;x<screenW;x++){int i=(y*screenW+x)*4;pixels[(screenH-1-y)*screenW+x]=0xff000000|((b.get(i)&255)<<16)|((b.get(i+1)&255)<<8)|(b.get(i+2)&255);}
        Bitmap bitmap=Bitmap.createBitmap(pixels,screenW,screenH,Bitmap.Config.ARGB_8888);listener.snapshot(bitmap);
    }
}
