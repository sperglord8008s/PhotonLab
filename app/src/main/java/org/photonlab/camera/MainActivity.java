package org.photonlab.camera;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Range;
import android.view.*;
import android.widget.*;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public final class MainActivity extends Activity {
    final Settings settings=new Settings(); final ExecutorService writer=Executors.newSingleThreadExecutor();
    GLSurfaceView gl; PreviewRenderer renderer; CameraEngine camera; SurfaceTexture texture;
    TextView status,info; Spinner cameraSelect,modeSelect,resSelect,viewSelect; SeekBar exposureBar,isoBar,gainBar,temporalBar,motionBar,spatialBar;
    CheckBox mono; String[] ids={}; boolean active=false,updating=false,boostSupported=false; String openedKey="";
    Range<Long> exposureRange; Range<Integer> isoRange;
    int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.BLACK);getWindow().setNavigationBarColor(Color.BLACK);
        camera=new CameraEngine(this,settings,new CameraEngine.Listener(){
            public void format(int w,int h,int orientation,boolean front,long generation){renderer.setFormat(new PreviewRenderer.Format(w,h,orientation,front,generation));runOnUiThread(()->info.setText(w+" × "+h+" · ISP camera stream"));}
            public void status(String s){runOnUiThread(()->status.setText(s));}
            public void capabilities(boolean boost,Range<Long> exposure,Range<Integer> iso){runOnUiThread(()->setCapabilities(boost,exposure,iso));}
        });
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(0xff15191e);
        root.setPadding(dp(8),dp(4),dp(8),dp(4));
        TextView heading=new TextView(this);heading.setText("PhotonLab  /  low-light camera");heading.setTextColor(0xffb9f0d9);heading.setTextSize(18);root.addView(heading);
        status=new TextView(this);status.setText("Camera inactive");status.setTextSize(13);root.addView(status);
        info=new TextView(this);info.setTextSize(12);root.addView(info);
        gl=new GLSurfaceView(this);gl.setEGLContextClientVersion(3);gl.setPreserveEGLContextOnPause(true);
        renderer=new PreviewRenderer(settings,gl,new PreviewRenderer.Listener(){
            public void ready(SurfaceTexture t){runOnUiThread(()->{texture=t;openedKey="";startIfReady();});}
            public void error(String msg){runOnUiThread(()->status.setText(msg));}
            public void snapshot(Bitmap b){save(b);}
        });
        gl.setRenderer(renderer);gl.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        root.addView(gl,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout actions=new LinearLayout(this);
        Button controls=new Button(this);controls.setText("Controls");actions.addView(controls,new LinearLayout.LayoutParams(0,-2,1));
        Button clear=new Button(this);clear.setText("Clear history");clear.setOnClickListener(v->renderer.resetHistory());actions.addView(clear,new LinearLayout.LayoutParams(0,-2,1));
        Button shot=new Button(this);shot.setText("Snapshot");shot.setOnClickListener(v->renderer.takeSnapshot());actions.addView(shot,new LinearLayout.LayoutParams(0,-2,1));root.addView(actions);
        ScrollView scroll=new ScrollView(this);LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);scroll.addView(panel);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,dp(245)));controls.setOnClickListener(v->scroll.setVisibility(scroll.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));
        try{ids=camera.ids();}catch(Exception e){status.setText(e.toString());}
        String[] names=new String[ids.length];for(int i=0;i<ids.length;i++)names[i]=camera.name(ids[i]);
        cameraSelect=spinner(panel,"Camera",names,0,()->{if(!updating){settings.mode=0;modeSelect.setSelection(0);restart();}});
        modeSelect=spinner(panel,"Sensor exposure",new String[]{"Auto","Hardware low-light boost","Manual exposure + ISO"},0,()->{
            if(updating)return;int m=modeSelect.getSelectedItemPosition();
            if(m==1&&!boostSupported||m==2&&exposureRange==null){toast("This camera does not expose that mode");modeSelect.setSelection(0);m=0;}
            settings.mode=m;manualControls();camera.apply();renderer.resetHistory();
        });
        resSelect=spinner(panel,"Processing resolution (max edge)",new String[]{"640 · fast","1280 · balanced","1920 · detail"},1,()->{if(updating)return;int i=resSelect.getSelectedItemPosition();int target=new int[]{640,1280,1920}[i];if(settings.maxWidth!=target){settings.maxWidth=target;restart();}});
        viewSelect=spinner(panel,"Comparison",new String[]{"Enhanced","Split: original | enhanced","Original ISP stream"},0,()->{if(updating)return;settings.view=viewSelect.getSelectedItemPosition();gl.requestRender();});
        gainBar=slider(panel,"Digital exposure",80,30,p->{settings.gainStops=p/10f;gl.requestRender();return String.format(Locale.US,"+%.1f EV",settings.gainStops);},"Software gain with a highlight shoulder; cannot recover uncaptured detail.");
        temporalBar=slider(panel,"Temporal accumulation",98,85,p->{settings.temporal=p/100f;renderer.resetHistory();return String.format(Locale.US,"%d%% (%.1f equivalent frames, static)",p,FilterMath.effectiveFrames(settings.temporal));},"More history reduces independent random noise in static areas but increases lag and ghosting risk.");
        motionBar=slider(panel,"Motion rejection threshold",99,15,p->{settings.motionThreshold=.005f+p*.002f;renderer.resetHistory();return String.format(Locale.US,"%.3f",settings.motionThreshold);},"Smaller values discard history sooner. Larger values retain more history even when objects move.");
        spatialBar=slider(panel,"Edge-aware spatial smoothing",100,35,p->{settings.spatial=p/100f;renderer.resetHistory();return p+"%";},"Four-neighbour edge-aware denoising. Higher settings can erase fine texture.");
        exposureBar=slider(panel,"Sensor exposure",1000,500,p->{if(exposureRange==null)return "Unsupported";settings.exposureNs=logLong(exposureRange.getLower(),exposureRange.getUpper(),p);if(!updating&&settings.mode==2){camera.apply();renderer.resetHistory();}return String.format(Locale.US,"%.2f ms requested",settings.exposureNs/1e6);},"Longer integration gathers more light but reduces frame rate and increases motion blur.");
        isoBar=slider(panel,"Sensor ISO",1000,500,p->{if(isoRange==null)return "Unsupported";settings.iso=(int)logLong(isoRange.getLower(),isoRange.getUpper(),p);if(!updating&&settings.mode==2){camera.apply();renderer.resetHistory();}return settings.iso+" requested";},"Sensor/ISP sensitivity; extra ISO does not add photons.");
        mono=new CheckBox(this);mono.setText("Monochrome enhanced view");mono.setOnCheckedChangeListener((b,c)->{settings.mono=c;gl.requestRender();});panel.addView(mono);
        Button reset=new Button(this);reset.setText("Restore enhancement defaults");reset.setOnClickListener(v->{gainBar.setProgress(30);temporalBar.setProgress(85);motionBar.setProgress(15);spatialBar.setProgress(35);mono.setChecked(false);viewSelect.setSelection(0);renderer.resetHistory();});panel.addView(reset);
        setContentView(root);manualControls();updateRotation();
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.CAMERA},1);
    }
    interface FormatValue {String apply(int p);}
    SeekBar slider(LinearLayout panel,String title,int max,int initial,FormatValue fn,String description){
        LinearLayout label=new LinearLayout(this);label.setGravity(Gravity.CENTER_VERTICAL);TextView t=new TextView(this);t.setTextSize(13);label.addView(t,new LinearLayout.LayoutParams(0,-2,1));
        Button help=new Button(this);help.setText("?");help.setContentDescription("About "+title);help.setMinWidth(0);help.setMinimumWidth(0);label.addView(help,new LinearLayout.LayoutParams(dp(48),dp(40)));help.setOnClickListener(v->new android.app.AlertDialog.Builder(this).setTitle(title).setMessage(description).setPositiveButton("OK",null).show());panel.addView(label);
        SeekBar bar=new SeekBar(this);bar.setMax(max);bar.setProgress(initial);t.setText(title+" · "+fn.apply(initial));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int p,boolean user){t.setText(title+" · "+fn.apply(p));}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});panel.addView(bar);return bar;
    }
    Spinner spinner(LinearLayout panel,String label,String[] options,int selection,Runnable action){
        TextView t=new TextView(this);t.setText(label);t.setTextSize(12);panel.addView(t);Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,options);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);if(options.length>0)s.setSelection(selection);panel.addView(s);
        s.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onItemSelected(AdapterView<?> p,View v,int position,long id){action.run();}public void onNothingSelected(AdapterView<?> p){}});return s;
    }
    static long logLong(long low,long high,int p){if(low<=0||high<=low)return low;return Math.round(Math.exp(Math.log(low)+p/1000.0*(Math.log(high)-Math.log(low))));}
    static int progress(long low,long high,long n){if(low<=0||high<=low)return 0;return (int)Math.round(1000*Math.max(0,Math.min(1,Math.log((double)n/low)/Math.log((double)high/low))));}
    void setCapabilities(boolean boost,Range<Long> exp,Range<Integer> iso){
        updating=true;boostSupported=boost;exposureRange=exp;isoRange=iso;
        if((settings.mode==1&&!boost)||(settings.mode==2&&exp==null)){settings.mode=0;modeSelect.setSelection(0);}
        if(exp!=null){int p=progress(exp.getLower(),exp.getUpper(),settings.exposureNs);exposureBar.setProgress(p);settings.exposureNs=exp.clamp(settings.exposureNs);}
        if(iso!=null){int p=progress(iso.getLower(),iso.getUpper(),settings.iso);isoBar.setProgress(p);settings.iso=iso.clamp(settings.iso);}
        updating=false;manualControls();
    }
    void manualControls(){if(exposureBar!=null)exposureBar.setEnabled(settings.mode==2&&exposureRange!=null);if(isoBar!=null)isoBar.setEnabled(settings.mode==2&&isoRange!=null);}
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    void restart(){openedKey="";renderer.resetHistory();startIfReady();}
    void startIfReady(){
        if(!active||texture==null||ids.length==0||checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)return;
        int selected=Math.max(0,cameraSelect.getSelectedItemPosition());String id=ids[selected],key=id+":"+settings.maxWidth;
        if(key.equals(openedKey))return;openedKey=key;camera.start(id,texture);
    }
    void updateRotation(){int r=getWindowManager().getDefaultDisplay().getRotation();renderer.displayDegrees=r==Surface.ROTATION_90?90:r==Surface.ROTATION_180?180:r==Surface.ROTATION_270?270:0;gl.requestRender();}
    @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);updateRotation();}
    @Override protected void onResume(){super.onResume();active=true;gl.onResume();updateRotation();startIfReady();}
    @Override protected void onPause(){active=false;openedKey="";camera.stop();renderer.resetHistory();gl.onPause();super.onPause();}
    @Override protected void onDestroy(){camera.destroy();writer.shutdown();super.onDestroy();}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] grants){super.onRequestPermissionsResult(r,p,grants);if(r==1&&grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED)startIfReady();else status.setText("Camera permission required");}
    void save(Bitmap b){
        writer.execute(()->{android.net.Uri uri=null;try{
            ContentValues cv=new ContentValues();cv.put(MediaStore.Images.Media.DISPLAY_NAME,"PhotonLab-"+System.currentTimeMillis()+".png");cv.put(MediaStore.Images.Media.MIME_TYPE,"image/png");cv.put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/PhotonLab");cv.put(MediaStore.Images.Media.IS_PENDING,1);
            uri=getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,cv);if(uri==null)throw new IllegalStateException("MediaStore rejected insert");
            try(OutputStream out=getContentResolver().openOutputStream(uri)){if(out==null||!b.compress(Bitmap.CompressFormat.PNG,100,out))throw new IllegalStateException("PNG write failed");}
            cv.clear();cv.put(MediaStore.Images.Media.IS_PENDING,0);getContentResolver().update(uri,cv,null,null);runOnUiThread(()->toast("Snapshot saved in Pictures/PhotonLab"));
        }catch(Exception e){if(uri!=null)getContentResolver().delete(uri,null,null);runOnUiThread(()->toast("Save failed: "+e.getMessage()));}finally{b.recycle();}});
    }
}
