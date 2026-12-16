// Run from the repository root. Exercise the production constructor and receiver
// with a deterministic FIFO worker blocked on restoration, without Android.
import {readFileSync,writeFileSync,mkdtempSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {execFileSync} from 'node:child_process';
const src = 'app/src/main/java/com/havalh6/viewer/';
const read = name => readFileSync(src + name + '.java','utf8');
const recorder = read('TripRecorder');
const activity = read('MainActivity');
function block(start,end) {
    const i = recorder.indexOf(start), j = recorder.indexOf(end,i);
    if (i < 0 || j < 0) throw Error(start);
    return recorder.slice(i,j);
}
const java = `
import java.util.*;
import java.util.function.Predicate;
class TripRecorder {
    static final String TAG="test";
    static final long BACKUP_MS=600000;
    static final Set<String> KEYS=Set.of("car.basic.driving_ready_state","car.ev_info.cur_battery_power_percentage");
    ${block("private static final String ACTION_VEHICLE_EVENT_CHANGED","private static final long TICK_MS")}
    ${activity.match(/private static final long\[\] SNAPSHOT_RETRY_DELAYS_MS[^;]+;/)[0]}
    Context app;
    HandlerThread thread;
    Handler worker;
    TripStore store;
    RangeLedger ledger;
    TripMapWorker maps;
    TripEngine engine;
    Runnable tick=()->{}, backupTick=()->{};
    static long now(){return 1;}
    static class Log { static void w(String tag,String msg,Throwable t){throw new AssertionError(t);} }
    static class HandlerThread {HandlerThread(String name){} void start(){} Object getLooper(){return this;}}
    static class Handler {
        Queue<Runnable> q=new ArrayDeque<>();
        Handler(Object looper){}
        void post(Runnable r){q.add(r);}
        void postDelayed(Runnable r,long ms){}
        void flush(){while(!q.isEmpty()) q.remove().run();}
    }
    record Intent(String k,String v) {String getStringExtra(String name){return name.equals("key")?k:v;}}
    static class IntentFilter extends HashSet<String>{
        IntentFilter(String action){add(action);}
        void addAction(String action){add(action);}
    }
    interface BroadcastReceiver {void onReceive(Context c,Intent i);}
    static class Context {
        BroadcastReceiver receiver;
        Handler target;
        void registerReceiver(BroadcastReceiver r,IntentFilter f,Object permission,Handler handler){
            assert receiver==null && f.contains("com.haval.vehicle.EVENT_CHANGED");
            receiver=r; target=handler;
        }
        void send(String k,String v){
            if(receiver!=null) target.post(()->receiver.onReceive(this,new Intent(k,v)));
        }
        void snapshot(){
            send("car.basic.driving_ready_state","1");
            send("car.ev_info.cur_battery_power_percentage","75");
            send("irrelevant","0");
        }
    }
    static class PersistBackup {static void restoreIfFresh(Context c){restoration.run();}}
    static Runnable restoration;
    record TripStore(Context app){
        static class Parked {double fuelPct,soc,lat,lon; long endMs;}
        Parked lastParked(){return new Parked();}
        Object loadCheckpoint(){return null;}
    }
    record RangeLedger(TripStore store){}
    record TripMapWorker(Context c,TripStore s){void sweepSoon(long ms){}}
    static class TripEngine {
        static final Set<String> RAW_KEYS=Set.of();
        TripEngine(TripRecorder r){}
        boolean restored,primed;
        void restore(Object saved,long t){restored=true;}
        void primeParked(double a,double b,double c,double d,long t){assert restored;primed=true;}
    }
    // The camera clips' telemetry and the gear feed (1.0.3): not part of the startup contract.
    static class ClipTelemetry {static ClipTelemetry peek(){return null;} static void get(Context c){} void signal(String k,String v){}}
    static class CameraRecorder {static void gearChanged(){}}
    static final String KEY_GEAR="car.basic.gear";
    int gear;
    List<String> seen=new ArrayList<>();
    void onSignal(String k,String v,long t){assert engine.primed;seen.add(v);}
    ${block("private final BroadcastReceiver signals","private final LocationListener gps")}
    ${block("private TripRecorder(Context appContext)", "/** trips.db copied")}
    public static void main(String[] args){
        for(boolean slow:List.of(false,true)){
            Context c=new Context();
            restoration=()->{if(slow){
                c.snapshot();
                for(long delay:SNAPSHOT_RETRY_DELAYS_MS) c.snapshot();
            }};
            TripRecorder r=new TripRecorder(c);
            r.worker.flush();
            if(!slow){c.snapshot();r.worker.flush();}
            int count=slow?SNAPSHOT_RETRY_DELAYS_MS.length+1:1;
            System.out.println("blocked="+slow+" readings="+r.seen);
            assert r.seen.size()==count*2 : "lost startup telemetry";
            for(int i=0;i<count;i++) assert r.seen.subList(i*2,i*2+2).equals(List.of("1","75"));
            c.send("car.basic.driving_ready_state","x".repeat(65537));
            c.send("car.basic.driving_ready_state","0");
            r.worker.flush();
            assert r.seen.size()==count*2+1 && r.seen.get(count*2).equals("0") : "oversized trip signal";
        }
    }
}
${read('TelemetryBatch').slice(read('TelemetryBatch').indexOf('final class TelemetryBatch'))}
`;
const dir=mkdtempSync(join(tmpdir(),'trip-start-'));
try {
    const path=join(dir,'TripRecorder.java');
    writeFileSync(path,java);
    execFileSync('java',['-ea',path],{stdio:'inherit'});
} finally {rmSync(dir,{recursive:true,force:true});}
