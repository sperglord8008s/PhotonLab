package org.photonlab.camera;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Range;
import android.util.Size;
import android.view.Surface;
import java.util.*;

final class CameraEngine {
    interface Listener {
        void format(int w,int h,int orientation,boolean front,long generation);
        void status(String message);
        void capabilities(boolean boost, Range<Long> exposure,Range<Integer> iso);
    }
    final CameraManager manager; final Settings settings; final Listener listener;
    final HandlerThread thread=new HandlerThread("PhotonLab-Camera"); final Handler handler;
    CameraDevice device; CameraCaptureSession session; Surface surface;
    CameraCharacteristics chars; CaptureRequest.Builder request;
    long generation=0, lastStats=0; int frameCount=0; long lastTimestamp=0;
    boolean boost=false, manual=false; long minDuration=0;
    CameraEngine(Context ctx, Settings s, Listener l) {
        manager=(CameraManager)ctx.getSystemService(Context.CAMERA_SERVICE); settings=s;listener=l;
        thread.start();handler=new Handler(thread.getLooper());
    }
    String[] ids() throws CameraAccessException { return manager.getCameraIdList(); }
    String name(String id) {
        try { Integer f=manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            return "Camera "+id+" · "+(f==null?"unknown":f==CameraCharacteristics.LENS_FACING_BACK?"rear":f==CameraCharacteristics.LENS_FACING_FRONT?"front":"external");
        } catch(Exception e){return "Camera "+id;}
    }
    void start(String id, SurfaceTexture texture) { handler.post(()->open(id,texture)); }
    void stop() { handler.post(this::close); }
    void destroy(){handler.post(()->{close();thread.quitSafely();});}
    void apply(){handler.post(this::configure);}
    void close(){
        generation++;
        if(session!=null){session.close();session=null;}
        if(device!=null){device.close();device=null;}
        if(surface!=null){surface.release();surface=null;}
        request=null;chars=null;
    }
    static boolean contains(int[] values,int needle){if(values!=null) for(int i:values)if(i==needle)return true;return false;}
    static Size choose(Size[] sizes,int max){
        if(sizes==null||sizes.length==0)throw new IllegalStateException("No SurfaceTexture sizes");
        Size best=null,smallest=sizes[0];
        for(Size s:sizes){
            long area=(long)s.getWidth()*s.getHeight();
            if(area<(long)smallest.getWidth()*smallest.getHeight())smallest=s;
            if(Math.max(s.getWidth(),s.getHeight())<=max && (best==null||area>(long)best.getWidth()*best.getHeight()))best=s;
        }
        return best==null?smallest:best;
    }
    @SuppressLint("MissingPermission") private void open(String id,SurfaceTexture texture){
        close();final long token=generation;
        try {
            chars=manager.getCameraCharacteristics(id);
            var map=chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if(map==null)throw new IllegalStateException("Missing stream map");
            Size size=choose(map.getOutputSizes(SurfaceTexture.class),settings.maxWidth);
            minDuration=map.getOutputMinFrameDuration(SurfaceTexture.class,size);
            texture.setDefaultBufferSize(size.getWidth(),size.getHeight());
            surface=new Surface(texture);
            int[] modes=chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES);
            boost=Build.VERSION.SDK_INT>=35&&contains(modes,CaptureRequest.CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY);
            Range<Long> exp=chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
            Range<Integer> iso=chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
            manual=contains(chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES),CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)&&exp!=null&&iso!=null;
            listener.capabilities(boost,manual?exp:null,manual?iso:null);
            Integer o=chars.get(CameraCharacteristics.SENSOR_ORIENTATION), f=chars.get(CameraCharacteristics.LENS_FACING);
            listener.format(size.getWidth(),size.getHeight(),o==null?0:o,f!=null&&f==CameraCharacteristics.LENS_FACING_FRONT,token);
            listener.status("Opening "+name(id)); lastStats=0;frameCount=0;lastTimestamp=0;
            manager.openCamera(id,new CameraDevice.StateCallback(){
                @Override public void onOpened(CameraDevice d){if(token!=generation){d.close();return;}device=d;createSession(token);}
                @Override public void onDisconnected(CameraDevice d){d.close();if(token==generation){close();listener.status("Camera disconnected");}}
                @Override public void onError(CameraDevice d,int error){d.close();if(token==generation){close();listener.status("Camera error "+error);}}
            },handler);
        }catch(Exception e){close();listener.status("Open failed: "+e.getMessage());}
    }
    private void createSession(long token){
        try{
            request=device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);request.addTarget(surface);
            device.createCaptureSession(Collections.singletonList(surface),new CameraCaptureSession.StateCallback(){
                @Override public void onConfigured(CameraCaptureSession s){if(token!=generation){s.close();return;}session=s;configure();}
                @Override public void onConfigureFailed(CameraCaptureSession s){s.close();if(token==generation){close();listener.status("Camera stream configuration failed");}}
            },handler);
        }catch(Exception e){close();listener.status("Session failed: "+e.getMessage());}
    }
    private void configure(){
        if(session==null||request==null||chars==null)return;
        try{
            int mode=settings.mode;
            request.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO);
            request.set(CaptureRequest.FLASH_MODE,CaptureRequest.FLASH_MODE_OFF);
            int[] af=chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            if(contains(af,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO))request.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
            if(mode==2&&manual){
                Range<Long> exp=chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
                Range<Integer> iso=chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
                Long max=chars.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION);
                long e=exp.clamp(settings.exposureNs);
                if(max!=null)e=Math.min(e,max);
                long duration=Math.max(Math.max(33_333_333L,minDuration),e+1_000_000L);
                if(max!=null)duration=Math.min(duration,max);
                request.set(CaptureRequest.CONTROL_AE_MODE,CaptureRequest.CONTROL_AE_MODE_OFF);
                request.set(CaptureRequest.SENSOR_EXPOSURE_TIME,e);
                request.set(CaptureRequest.SENSOR_SENSITIVITY,iso.clamp(settings.iso));
                request.set(CaptureRequest.SENSOR_FRAME_DURATION,duration);
            }else{
                request.set(CaptureRequest.SENSOR_EXPOSURE_TIME,null);request.set(CaptureRequest.SENSOR_SENSITIVITY,null);request.set(CaptureRequest.SENSOR_FRAME_DURATION,null);
                request.set(CaptureRequest.CONTROL_AE_MODE,mode==1&&boost?CaptureRequest.CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY:CaptureRequest.CONTROL_AE_MODE_ON);
                Range<Integer>[] ranges=chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
                Range<Integer> best=null;
                if(ranges!=null)for(Range<Integer> r:ranges)if(r.getUpper()<=30&&(best==null||r.getUpper()>best.getUpper()||(r.getUpper().equals(best.getUpper())&&r.getLower()<best.getLower())))best=r;
                if(best!=null)request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,best);
            }
            session.setRepeatingRequest(request.build(),new CameraCaptureSession.CaptureCallback(){
                @Override public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest r,TotalCaptureResult result){
                    if(s!=session)return;
                    Long ts=result.get(CaptureResult.SENSOR_TIMESTAMP);if(ts==null)return;
                    if(lastStats==0){lastStats=ts;lastTimestamp=ts;frameCount=0;}
                    if(ts>lastTimestamp)frameCount++;lastTimestamp=ts;
                    if(ts-lastStats>=750_000_000L){
                        double fps=frameCount*1e9/(ts-lastStats);frameCount=0;lastStats=ts;
                        Long e=result.get(CaptureResult.SENSOR_EXPOSURE_TIME);Integer iso=result.get(CaptureResult.SENSOR_SENSITIVITY);
                        Integer ae=result.get(CaptureResult.CONTROL_AE_MODE);
                        String mode=ae!=null&&ae==0?"MANUAL":ae!=null&&ae==CaptureRequest.CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY?"LLB requested":"AUTO";
                        listener.status(String.format(Locale.US,"%s  |  %s  |  ISO %s  |  %.1f sensor fps",mode,e==null?"—":String.format(Locale.US,"%.1f ms",e/1e6),iso==null?"—":iso.toString(),fps));
                    }
                }
                @Override public void onCaptureFailed(CameraCaptureSession s,CaptureRequest r,CaptureFailure f){if(s==session)listener.status("Capture failed: "+f.getReason());}
            },handler);
        }catch(Exception e){listener.status("Settings rejected: "+e.getMessage());}
    }
}
