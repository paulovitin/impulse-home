// Compile the production router and Intent builders against in-memory Android doubles.
// Expected messages were recorded from the original 8ddc460 handlers in gesture order.
import { readFileSync, writeFileSync, mkdtempSync, rmSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import assert from 'node:assert/strict';
import { checkReceiverTraces, checkVehicleFeedback, exerciseGestures } from './vehicle-command-gestures.mjs';

// Pass captured values as data, never as Java source. No device is needed for replay.
const {values} = parseArgs({options: {
  replay: {type: 'string'}, report: {type: 'string'}, companion: {type: 'string'},
  feedback: {type: 'string'},
}});
const sequences = JSON.parse(readFileSync(new URL('./fixtures/vehicle-commands.json', import.meta.url), 'utf8'));
const reference = sequences.all;
assert.equal(reference.length, 39);
assert.equal(new Set(reference.map(([key]) => key)).size, 39);
if (values.feedback !== undefined) {
  const {feedback} = JSON.parse(readFileSync(values.feedback, 'utf8'));
  assert.ok(feedback, 'Missing Android feedback capture');
  checkVehicleFeedback(reference, feedback);
}
const report = values.report === undefined ? null : JSON.parse(readFileSync(values.report, 'utf8'));
if (values.report !== undefined) assert.ok(report?.commands?.groups, 'Missing Android command report');
const additional = exerciseGestures(sequences, report?.commands);
const pedal = sequences.pedal;
if (report) checkReceiverTraces(report, pedal);
additional.push(...pedal);
let samples = reference.flat();
if (values.replay !== undefined) {
  const run = JSON.parse(readFileSync(values.replay, 'utf8'));
  const captures = run.results.filter(r => r.mode === 'commands');
  assert.ok(run.complete && captures.length === 1 && captures[0].passed, 'Need one passing commands capture');
  const payloads = captures[0].status.filter(s => s.startsWith('commands='));
  assert.equal(payloads.length, 1);
  const entries = Object.entries(JSON.parse(payloads[0].slice('commands='.length)));
  assert.equal(entries.length, 39, 'Expected all original dashboard routes');
  for (const [key, value] of entries) {
    assert.match(key, /^[a-z_.]+$/);
    assert.equal(typeof value, 'string');
    assert.ok(value.length <= 64);
  }
  assert.deepEqual(Object.fromEntries(entries), Object.fromEntries(reference),
    'Native dashboard commands differ from the recorded command sequence');
  samples = entries.flat();
}

const read = name => readFileSync(new URL('../app/src/main/java/com/havalh6/viewer/' + name + '.java', import.meta.url), 'utf8');
const activity = read('MainActivity');
const launcherChange = read('NativeLauncherChange');
const home = read('NativeHome');
const subscribe = activity.indexOf('registerReceiver(launcherPackageReceiver, pkgFilter)');
assert.ok(subscribe >= 0 && subscribe < activity.indexOf('vehicleAccess = resolveVehicleChannels();'),
  'Subscribe before resolving initial receiver state');
assert.match(activity, /resumeVehicleChannels\(\);\s*activityResumed = true;\s*if \(home != null\) home.resume\(\);/);
const blocks = src => [...src.matchAll(/^    (?:private |public |protected |@Override |static |final )*\w[^\n;]*\{\s*\n[\s\S]*?^    \};?/gm)].map(m => m[0]);
function containing(src, marker) {
  const matches = blocks(src).filter(b => b.includes(marker));
  assert.equal(matches.length, 1, 'expected one source block containing ' + marker);
  return matches[0];
}
const api = containing(activity, 'String EXTRA_CALLER');
const bridge = containing(activity, 'new Intent(ACTION_VEHICLE_COMMAND)');
const identity = containing(activity, 'PendingIntent.getBroadcast(');
const snapshot = containing(activity, 'new Intent(ACTION_REQUEST_SNAPSHOT)');
assert.match(containing(activity, 'super.onDestroy();'), /releaseVehicleBridge\(\);\s*if \(home != null\) home.release\(\);/);
const receive = containing(activity, 'key = intent.getStringExtra("key")');
const route = containing(home, 'vehicle.');
const gate = containing(home, 'demo || activity.vehicleAccess()');
const panels = read('NativePanels');
const status = read('NativePanelStatus');
const driving = read('NativePanelDrivingData');
const pendingMethods = [
  'class Signal {', 'void rememberWrite(', 'void expireWrites()', 'void retryClimate(',
  'void cancelClimateRetries()', 'void supersedeClimateAdjustment(', 'boolean confirmWrite(',
  'void discardUnsupportedSeat(', 'NativePanelClimatePending.Phase climatePending(',
  'boolean write(', 'void stageWrite(', 'void discardStage(', 'class StagedWrite ',
  'String value(String key, String example)', 'void supersedeSyncedPassenger(',
].map(marker => containing(panels, marker)).join('\n');
for (const [name, effect] of [
  ['boolean write(', 'rememberWrite('],
  ['void stageWrite(', 'staged.put('],
  ['void retryClimate(', 'host.onCommand('],
]) {
  const body = containing(panels, name);
  const gate = body.indexOf('host.requestCarDataWrite()');
  assert.ok(gate >= 0 && gate < body.indexOf(effect), 'Require data access before ' + effect);
}
// The short overload delegates to the same gate as a roof slider gesture.
const bodyMethods = panels.replace(/int percent,\s+NativePanelRoofGesture gesture\)/g, 'int percent, NativePanelRoofGesture gesture)');
const delegate = containing(bodyMethods, 'int panel, int percent) {');
assert.match(delegate, /\{\s*return bodyCommand\(command, value, target, panel, percent, null\);\s*\}$/);
const bodyCommand = containing(bodyMethods, 'bodyCommands.begin(');
assert.match(bodyCommand, /boolean bodyCommand\([^)]*NativePanelRoofGesture gesture\)/);
const permission = bodyCommand.indexOf('host.requestVehicleControl()');
for (const effect of ['bodyCommands.begin(', 'host.onCommand(', 'host.onOpening(']) {
  assert.ok(permission >= 0 && permission < bodyCommand.indexOf(effect), 'Require vehicle access before ' + effect);
}
assert.match(home, /boolean requestVehicleControl\(\) \{ return requestChannel\(false\);/);
assert.match(home, /boolean requestCarDataWrite\(\) \{ return requestChannel\(true\);/);
const declarations = [...activity.matchAll(/^    private static final (?:String (?:ACTION_\w+|\w+_PACKAGE)\s*=\s*"[^"]+"|java.util.Set<String> \w+\s*=[\s\S]*?\)\));/gm)]
  .map(m => m[0]).filter(s => !s.includes('BOTTOM_CARD_ACTIONS'));
const getName = s => s.match(/(\w+)\s*\(/)[1];
const registration = activity.match(/IntentFilter (\w+) = new IntentFilter\(ACTION_VEHICLE_EVENT_CHANGED\);[^{}]*?registerReceiver\([^;]+;/)[0];
const publisher = values.companion === undefined ? null
  : (await import('./vehicle-command-snapshot.mjs')).companionSnapshot(values.companion, containing);
const harness = `
package com.havalh6.viewer;
import java.util.*;
import com.havalh6.viewer.NativePanelClimatePending.ClimateEvent;
import com.havalh6.viewer.NativePanelClimatePending.Request;
${publisher?.imports ?? ''}
class Contract {
    ${launcherChange.slice(launcherChange.indexOf('enum NativeLauncherChange'))}
    final Map<String,Object> packageIconBitmaps = new HashMap<>();
    final Set<String> packageIconMiss = new HashSet<>();
    static final String TAG = "test";
    static final String DEST = "br.com.redesurftank.havalshisuku";
    final String viewer;
    String getPackageName() { return viewer; }
    Contract(String viewer) {
        this.viewer=viewer;
        vehicleAccess=ImpulseViewerAccess.check(viewer,true,1,true);
    }
    static class Log {
        static final List<String> calibration = new ArrayList<>();
        static void w(Object... args) {
            if (args.length > 1 && String.valueOf(args[1]).startsWith("CarSignal ")) {
                calibration.add(String.valueOf(args[1]));
            }
        }
        static void e(Object... args) { throw new AssertionError(Arrays.toString(args)); }
    }
    static class Intent {
        static final int FLAG_RECEIVER_FOREGROUND = 0x10000000;
        int flags;
        String action, pkg;
        static final String ACTION_PACKAGE_ADDED="added", ACTION_PACKAGE_REMOVED="removed",
                ACTION_PACKAGE_FULLY_REMOVED="removedFully", ACTION_PACKAGE_CHANGED="changed",
                EXTRA_REPLACING="replacing", EXTRA_CHANGED_COMPONENT_NAME_LIST="names";
        Intent getData() { return this; }
        String getSchemeSpecificPart() { return pkg; }
        boolean getBooleanExtra(String key, boolean fallback) { return fallback; }
        String[] getStringArrayExtra(String key) { return (String[])extras.get(key); }
        Map<String,Object> extras = new HashMap<>();
        Intent(String a) { action = a; }
        Intent setPackage(String p) { pkg = p; return this; }
        Intent addFlags(int bits) { flags |= bits; return this; }
        Intent putExtra(String k,Object v) { extras.put(k,v); return this; }
        String getStringExtra(String k) { return (String)extras.get(k); }
        String getAction() { return action; }
    }
    static class PendingIntent {
        static final int FLAG_IMMUTABLE=1, FLAG_UPDATE_CURRENT=2;
        static PendingIntent getBroadcast(Contract owner,int code,Intent target,int flags) {
            assert (flags & FLAG_IMMUTABLE) != 0;
            assert owner.getPackageName().equals(target.pkg);
            assert "com.havalh6.viewer.API_IDENTITY".equals(target.action);
            return new PendingIntent();
        }
    }
    static class Context {}
    interface BroadcastReceiver { void onReceive(Context c,Intent i); }
    static class IntentFilter extends HashSet<String> {
        IntentFilter(String action) { add(action); }
        void addAction(String action) { add(action); }
    }
    IntentFilter subscribed;
    BroadcastReceiver listener;
    void registerReceiver(BroadcastReceiver receiver,IntentFilter filter) {
        listener=receiver; subscribed=filter;
    }
    static class SystemClock {
        static long now;
        static long uptimeMillis(){return 0;}
        static long elapsedRealtime(){return now;}
    }
    void suppress(long t) {}
    String notice;
    void toast(String t) { notice=t; }
    static class ResolveInfo {
        boolean exported = true;
        String packageName = DEST, name, permission;
        ResolveInfo activityInfo = this;
    }
    static class ApplicationInfo {
        boolean enabled=true;
        ApplicationInfo metaData;
        int version;
        int getInt(String key,int fallback) {
            assert key.equals("impulse.native.commands");
            return version;
        }
    }
    static class PackageManager {
        static final int GET_META_DATA=128, SIGNATURE_MATCH=0, PERMISSION_GRANTED=0;
        static class NameNotFoundException extends Exception {}
        boolean installed=true, sameSigner=true;
        final ApplicationInfo companion = new ApplicationInfo();
        PackageManager() { companion.metaData=companion; companion.version=1; }
        ApplicationInfo getApplicationInfo(String pkg,int flags) throws NameNotFoundException {
            assert DEST.equals(pkg);
            if(!installed) throw new NameNotFoundException();
            return companion;
        }
        int checkSignatures(String viewer,String pkg) {
            assert ImpulseViewerAccess.PARALLEL.equals(viewer) && DEST.equals(pkg);
            return sameSigner ? SIGNATURE_MATCH : -1;
        }
        boolean protectedBody, protectedData;
        String bodyClass=".Body", dataClass=".Data";

        int mask, calls;
        List<ResolveInfo> queryBroadcastReceivers(Intent intent, int flags) {
            calls++;
            assert flags == 0 && DEST.equals(intent.pkg);
            boolean data = intent.action.equals(DEST + ".ACTION_UPDATE_CAR_DATA");
            assert data || intent.action.equals(DEST + ".ACTION_VEHICLE_COMMAND");
            // Masks 0..3 select available receivers. Inject each fault first
            // on body (4..8), then on data (9..13), keeping its peer healthy.
            int fault = mask - (data ? 9 : 4);
            if (fault==0) throw new SecurityException();
            ResolveInfo receiver = new ResolveInfo();
            receiver.name = DEST + (data ? dataClass : bodyClass);
            if(data ? protectedData : protectedBody) receiver.permission="example.CONTROL";
            if (fault==1) return List.of(receiver, receiver);
            if (fault==2) receiver.exported=false;
            if (fault==3) receiver.packageName="other";
            if (fault==4) receiver.activityInfo=null;
            return mask<4 && (mask & (data ? 2 : 1))==0 ? List.of() : List.of(receiver);
        }
    }
    final PackageManager pm = new PackageManager();
    PackageManager getPackageManager() { return pm; }
    boolean permissionGranted;
    int checkSelfPermission(String permission) {
        assert "example.CONTROL".equals(permission);
        return permissionGranted ? PackageManager.PERMISSION_GRANTED : -1;
    }
    ${containing(activity,'pm.checkSignatures(viewer, IMPULSE_PACKAGE)')
        .replaceAll('android.content.pm.', '').replace('Context context','Contract context')}
    String bodyReceiver, dataReceiver;
    boolean vehicleResumedOnce, protectedCommandReceiver, packageWatchFailed;
    ${containing(activity,'private void resumeVehicleChannels()')}
    ${containing(activity,'private void refreshVehicleChannels(')}
    Object launcherIconsLayout;
    Contract climateHandoff;
    void rebindDockPackage(String pkg,boolean flag) {}
    void removeDockPackage(String pkg,boolean flag) {}
    boolean isProbablyEmulator() { return true; }
    void start() {}
    void stop() {}
    final List<Long> snapshotDelays = new ArrayList<>();
    void postDelayed(Runnable r,long delay) {
        assert delay>0;
        if (r == retryTelemetrySnapshot) snapshotDelays.add(delay);
        queued.add(r);
    }
    void removeCallbacks(Runnable r) { queued.removeIf(task -> task==r); }
    static class NativePanels {
        static boolean vehicleSignal(String key) { return key.startsWith("car."); }
        static void removeVehicleSignals(Map<String,String> map) { map.keySet().removeIf(NativePanels::vehicleSignal); }
    }
    static class NativePanelClimate {
        static final String POWER="car.hvac.power_mode", DRIVER="car.hvac.driver_temperature",
                PASS="car.hvac.pass_temperature", SYNC="car.hvac.sync_enable", FAN="car.hvac.fan_speed";
    }
    static class NativePanelDriving { static final String DRIVE="car.drive_setting.drive_mode"; }
    static class NativePanelDrivingData {
        ${driving.match(/^    static final String (?:ESP|PEDAL)_KEY = "[^"]+";/gm).join('\n')}
        ${containing(driving, 'String toggleState(')}
        ${containing(driving, 'boolean isToggle(')}
        ${containing(driving, 'boolean toggleConfirmed(')}
    }
    // Run the production expiry and dispatch methods with a clock we can move
    // to either side of the deadline, including between posting and delivery.
    static class ClimateWatch {
        ${pendingMethods}
        final ClimateWatch host=this,handler=this;
        ${panels.match(/^    private final Map<String, Signal> pending = [^;]+;/m)[0]}
        final Map<String,StagedWrite> staged=new HashMap<>();
        final Map<String,String> preview=new HashMap<>();
        void scheduleWriteExpiry() {}
        void removeCallbacks(Runnable r) {}
        final List<String> deliveries=new ArrayList<>();
        final List<Runnable> callbacks=new ArrayList<>();
        final Runnable expireWrites=this::expireWrites;
        static final long WRITE_MS=8000;
        boolean released,demo,foreground=true,live=true,allowed=true;
        String confirmed="";
        String confirmedValue(String key) {return confirmed;}
        boolean requestCarDataWrite() {return allowed;}
        boolean latchedLive(String key) {return live;}
        boolean demo() {return demo;}
        void dirty(String key) {}
        void onPanelChanged() {}
        void onCommand(String key,String value) {deliveries.add(key+"="+value);}
        void postDelayed(Runnable task,long ms) {assert (task==expireWrites || task instanceof StagedWrite) && ms>0;}
        void post(Runnable task) {callbacks.add(task);}
        void drain() {callbacks.forEach(Runnable::run);callbacks.clear();}
        void randomizedWrites() {
            Random random=new Random(0x4ac);
            String key=NativePanelClimate.FAN, sent=null, draft=null;
            boolean local=false, cancelled=false, retried=false, retryQueued=false;
            long at=0;
            int[] delays={1,259,260,320,1999,2000,2001,3999,4000};
            SystemClock.now=0;
            for(int step=0;step<2000;step++) {
                String value=Integer.toString(1+random.nextInt(7));
                int event=random.nextInt(8);
                deliveries.clear();
                String expected=null;
                if(event==0) {
                    stageWrite(key,value);
                    draft=value;
                    cancelled=true;
                    retryQueued=false;
                } else if((event==1 && draft!=null) || event==2) {
                    local=event==2 && random.nextBoolean();
                    sent=event==1 ? draft : value;
                    if(event==1) staged.get(key).run();
                    else {
                        demo=local;
                        assert write(key,value);
                        demo=false;
                    }
                    draft=null;
                    at=SystemClock.now;
                    retried=cancelled=retryQueued=false;
                    if(!local) expected=sent;
                } else if(event==3) {
                    SystemClock.now+=delays[random.nextInt(delays.length)];
                } else if(event==4 || event==5) {
                    expireWrites();
                    long age=SystemClock.now-at;
                    if(sent!=null && age >= (local ? 260 : 4000)) {
                        sent=null;
                        retryQueued=false;
                    } else if(sent!=null && age>=2000 && !retried) {
                        retried=true;
                        retryQueued=!cancelled;
                    }
                } else if(event==6 && sent!=null) {
                    assert confirmWrite(key,sent)==!local;
                    if(!local) {sent=null; retryQueued=false;}
                } else {
                    drain();
                    if(retryQueued && SystemClock.now-at<4000) expected=sent;
                    retryQueued=false;
                }
                assert deliveries.equals(expected==null ? List.of() : List.of(key+"="+expected)) : step;
                assert staged.containsKey(key)==(draft!=null) : step;
                assert pending.containsKey(key)==(sent!=null) : step;
                if(sent!=null) assert pending.get(key).value.equals(sent) : step;
                var phase = draft!=null ? NativePanelClimatePending.Phase.WAITING
                        : sent==null ? NativePanelClimatePending.Phase.NONE
                        : retried ? NativePanelClimatePending.Phase.RETRY : NativePanelClimatePending.Phase.WAITING;
                assert climatePending(key)==phase : "visible phase at "+step;
            }
            SystemClock.now=0;
        }
        void seatLimitChanged() {
            String left=NativePanelClimatePending.DRIVER_SEAT, right=NativePanelClimatePending.PASSENGER_SEAT;
            SystemClock.now=0;
            rememberWrite(left,"3",false);
            rememberWrite(right,"1",false);
            SystemClock.now=2000;
            expireWrites();
            int maximum=NativePanelClimatePending.seatLimit("{1,2}",false);
            discardUnsupportedSeat(left,maximum);
            discardUnsupportedSeat(right,maximum);
            drain();
            assert deliveries.equals(List.of(right+"=1")) : "unsupported seat retry "+deliveries;
            assert !pending.containsKey(left) && pending.containsKey(right);
            SystemClock.now=0;
        }
        void sharedTemperature(boolean sync) {
            String pass=NativePanelClimate.PASS, driver=NativePanelClimate.DRIVER;
            confirmed=sync?"1":"0";
            SystemClock.now=0;
            assert write(pass,"23.5");
            SystemClock.now=2000;
            expireWrites(); // Retry already posted, not yet sent.
            assert write(driver,"24.0");
            assert confirmWrite(driver,"24.0");
            drain();
            assert deliveries.equals(sync ? List.of(pass+"=23.5",driver+"=24.0")
                    : List.of(pass+"=23.5",driver+"=24.0",pass+"=23.5")) : deliveries;
            deliveries.clear();
            stageWrite(pass,"22.5");
            StagedWrite older=staged.get(pass);
            stageWrite(driver,"25.0");
            older.run();
            stageWrite(pass,"26.0");
            staged.get(driver).run();
            staged.get(pass).run();
            assert deliveries.equals(sync ? List.of(driver+"=25.0",pass+"=26.0")
                    : List.of(pass+"=22.5",driver+"=25.0",pass+"=26.0")) : deliveries;
            allowed=false;
            assert !write(driver,"27.0");
            assert pending.containsKey(pass);
            SystemClock.now=0;
        }
        void combo(boolean replace) {
            String power="car.hvac.power_mode", fan="car.hvac.fan_speed", ac="car.hvac.ac_enable";
            SystemClock.now=0;
            rememberWrite(power,"1",false);
            rememberWrite(fan,"1",false);
            rememberWrite(ac,"1",false);
            if(replace) {
                SystemClock.now=80;
                rememberWrite(fan,"5",false);
                assert !confirmWrite(fan,"1") : "late fan echo confirmed its replacement";
            }
            SystemClock.now=2100;
            expireWrites();
            drain();
            assert deliveries.equals(replace ? List.of(power+"=1",ac+"=1",fan+"=5")
                    : List.of(power+"=1",fan+"=1",ac+"=1")) : "climate retry order "+deliveries;
            SystemClock.now=4000;
            expireWrites();
            assert pending.size()==(replace ? 1 : 0);
            SystemClock.now=4080;
            expireWrites();
            drain();
            assert pending.isEmpty() && deliveries.size()==3;
            SystemClock.now=0;
        }
        void run(String key,String value) {
            SystemClock.now=0;
            rememberWrite(key,value,false);
            SystemClock.now=1999; expireWrites(); drain();
            assert deliveries.isEmpty() : "early retry "+key;
            SystemClock.now=2000; expireWrites(); drain();
            List<String> expected=List.of(key+"="+value);
            assert deliveries.equals(expected) : "missing or wrong retry "+key;
            SystemClock.now=3999; expireWrites(); drain();
            SystemClock.now=4000; expireWrites(); drain();
            assert deliveries.equals(expected) && pending.isEmpty() : "extended request "+key;
            for(int cause=0;cause<10;cause++) {
                ClimateWatch w=new ClimateWatch();
                SystemClock.now=0;
                w.rememberWrite(key,value,false);
                SystemClock.now=2000;
                w.expireWrites();
                assert w.callbacks.size()==1;
                switch(cause) {
                    case 0: assert w.confirmWrite(key,value); break;
                    case 1: w.rememberWrite(key,value,false); break;
                    case 2: w.supersedeClimateAdjustment(key); break;
                    case 3: w.cancelClimateRetries(); break;
                    case 4: w.foreground=false; break;
                    case 5: w.live=false; break;
                    case 6: w.allowed=false; break;
                    case 7: w.pending.clear(); break;
                    case 8: w.demo=true; break;
                    case 9: SystemClock.now=4000; break;
                }
                w.drain();
                assert w.deliveries.isEmpty() : "stale retry "+key+" case "+cause;
                if(cause==1) assert w.pending.get(key).climate==Request.SENT : "replacement lost";
            }
            SystemClock.now=0;
        }
    }
    int resets;
    void onVehicleServiceChanged() { resets++; }
    ${containing(activity,'private boolean commandComponentsChanged(')}
    ${containing(activity,'void onLauncherPackageEvent(')}

    ${containing(activity,'pm.queryBroadcastReceivers(new Intent(action)').replaceAll('android.content.pm.ActivityInfo','ResolveInfo')}
    ${containing(activity,'return ImpulseViewerAccess.channels(')}

    void queueRail(long delay) {}
    void previewCommand(String command,String value) {}
    final List<Runnable> queued = new ArrayList<>();
    boolean defer;
    void post(Runnable task) { if(defer) queued.add(task); else task.run(); }
    boolean debug;
    boolean isDebuggableBuild() { return debug; }
    Contract activity=this, mainHandler=this, home=this, controls=this, climatePulse=this;
    boolean released, demo;
    int vehicleSession;
    ImpulseViewerAccess vehicleAccess;
    ImpulseViewerAccess vehicleAccess() { return vehicleAccess; }
    long nextControlNotice;
    final List<Intent> sent = new ArrayList<>();
    void sendBroadcast(Intent i) { sent.add(i); }
    final List<String> events = new ArrayList<>();
    static class NativePanelStatus {
        ${status.match(/static final String WINDOWS = [^;]+;/)[0]}
        ${status.match(/static final String (?:DOORS|SUN|SHADE) = [^;]+;/g).join('\n')}
        ${status.match(/private static final String\[\] CORNERS = [^;]+;/)[0]}
        static class MotionEvent {
            static final int ACTION_DOWN=0, ACTION_UP=1, ACTION_CANCEL=3;
            int action;
            MotionEvent(int action) { this.action=action; }
            static MotionEvent obtain(MotionEvent e) { return new MotionEvent(e.action); }
            void setAction(int value) { action=value; }
            int getActionMasked() { return action; }
            void recycle() {}
        }
        static class View {
            interface OnTouchListener {}
            final Queue<Runnable> queue=new ArrayDeque<>();
            Runnable click;
            boolean isAttachedToWindow() { return true; }
            boolean post(Runnable r) { return queue.add(r); }
            void onTouchEvent(MotionEvent e) { if(e.action==MotionEvent.ACTION_UP) post(click); }
        }
        static class VisibleStatus { Snapshot current; }
        static class Snapshot {
            int session;
            boolean demo;
            double[] windows={1,1,1,1};
        }
        ${containing(status,'class OpeningPress<')}
        ${containing(status,'class WindowPress extends')}
        static void checkQueuedGroupClick() {
            for(int corner:new int[]{WindowPress.TOGGLE_ALL,WindowPress.FIXED}) {
                VisibleStatus data=new VisibleStatus();
                data.current=new Snapshot();
                WindowPress press=new WindowPress(data,corner);
                View button=new View();
                List<String> actions=new ArrayList<>();
                button.click=()->{
                    if(press.accepts(data.current)) actions.add(corner==WindowPress.FIXED
                            || reportedWindows(data.current.windows,true)==0 ? "open_windows":"close_windows");
                };
                press.onTouch(button,new MotionEvent(MotionEvent.ACTION_DOWN));
                press.onTouch(button,new MotionEvent(MotionEvent.ACTION_UP));
                data.current=new Snapshot();
                if(corner==WindowPress.FIXED) data.current.session++;
                else data.current.windows[0]=3;
                // A direct accessibility click can run before View's posted click.
                button.click.run();
                while(!button.queue.isEmpty()) button.queue.remove().run();
                assert actions.isEmpty() : "touch replayed after accessibility click: "+actions;
                button.click.run();
                String expected=corner==WindowPress.FIXED ? "open_windows":"close_windows";
                assert actions.equals(List.of(expected)) : "accessibility click lost after cleanup";
                actions.clear();
                press.onTouch(button,new MotionEvent(MotionEvent.ACTION_DOWN));
                press.onTouch(button,new MotionEvent(MotionEvent.ACTION_UP));
                button.click.run();
                while(!button.queue.isEmpty()) button.queue.remove().run();
                assert actions.equals(List.of(expected)) : "duplicate click on stable reading";
            }
        }
        ${containing(status,'static boolean windowConfirmed(')}
        ${containing(status,'static boolean windowsConfirmed(')}
        ${containing(status,'static int reportedWindows(')}
        ${containing(status,'static boolean sameWindowAction(')}
    }
    double[] windows;
    void setSignal(String k,String v) {
        events.add(k+"="+v);
        if(NativePanelStatus.WINDOWS.equals(k))
            windows=Arrays.stream(v.substring(1,v.length()-1).split(",")).mapToDouble(Double::parseDouble).toArray();
    }

    ${declarations.join('\n')}
    ${api}
    ${activity.match(/private android\.app\.PendingIntent \w+;/)[0]}
    ${identity}
    ${snapshot}
    ${activity.match(/private static final long\[\] SNAPSHOT_RETRY_DELAYS_MS[^;]+;/)[0]}
    ${activity.match(/private final Runnable retryTelemetrySnapshot[^;]+;/)[0]}
    ${containing(activity,'void scheduleTelemetrySnapshotRequests()')}
    ${containing(activity,'void releaseVehicleBridge()')}
    ${containing(activity,'level <= 100')}
    ${bridge}
    ${bridge.match(/class (\w+)/)[1]} vehicle = new ${bridge.match(/class (\w+)/)[1]}();
    ${gate}
    ${route}
    ${activity.match(/private final [\w.]+<String, String> telemetryCache[^;]+;/)[0]}
    ${activity.match(/private final TelemetryBatch [^;]+;/)[0]}
    ${containing(activity,'::setSignal')}
    // The A/C overlay drawn over other apps reads every signal; it plays no part in the contract.
    static class ClimateOverlay { void onSignal(String key, String value) {} }
    ClimateOverlay climateOverlay;
    ${containing(activity,'telemetryCache.put(key, value)')}
    ${receive}
    ${publisher?.code ?? ''}

    void command(String key,String value) { ${getName(route)}(key,value); }
    Intent take(String action) {
        assert sent.size()==1 : action+" sent "+sent.size();
        Intent i=sent.remove(0);
        assert action.equals(i.action) && DEST.equals(i.pkg) : i.action+" to "+i.pkg;
        return i;
    }
    final Set<String> tested = new HashSet<>();
    void check(String key,String value,boolean write,String expected) {
        tested.add(key);
        command(key,value);
        Intent i=take(DEST+(write?".ACTION_UPDATE_CAR_DATA":".ACTION_VEHICLE_COMMAND"));
        verifyPayload(i,key,write,expected);
    }
    void verifyPayload(Intent i,String key,boolean write,String expected) {
        assert i.flags == Intent.FLAG_RECEIVER_FOREGROUND : "user command waiting in background queue " + key;
        assert i.extras.remove("caller") instanceof PendingIntent;
        assert key.equals(i.extras.remove(write?"key":"command")) : key;
        if(expected!=null) assert expected.equals(i.extras.remove("value")) : key;
        assert i.extras.isEmpty() : i.extras;
    }
    void queueSession(Set<String> routes) {
        assert sent.isEmpty();
        queued.clear();
        events.clear();
        defer=true;
        for(String key:routes) command(key,VEHICLE_COMMANDS_WITHOUT_VALUE.contains(key)?"":"1");
        assert queued.size()==routes.size() && sent.isEmpty();
        // Read-only temperatures can be batched. Command targets must be current at click time.
        receiveSignal("car.basic.outside_temp","1");
        receiveSignal("sample","1");
        assert queued.size()==routes.size()+1 : "telemetry should share one pending flush";
    }
    void flushSession() {
        defer=false;
        queued.forEach(Runnable::run);
        queued.clear();
    }
    void randomizedSessions() {
        Random random=new Random(0x51a7);
        List<String> pending=new ArrayList<>(), expected=new ArrayList<>();
        defer=true;
        for(int step=0;step<1200;step++) {
            int event=random.nextInt(6);
            if(event<4) {
                String key=event==0 ? "car.basic.outside_temp" : event==1 ? NativePanelClimate.FAN : "sample";
                receiveSignal(key,Integer.toString(step));
                pending.add(key+"="+step);
            } else if(event==4) {
                refreshVehicleChannels(true,true);
                pending.removeIf(entry->entry.startsWith("car."));
            } else {
                flushSession();
                defer=true;
            }
            if(event==1 || event>=4) {expected.addAll(pending); pending.clear();}
            assert events.equals(expected) : "delivery order at "+step;
            assert queued.size()==(pending.isEmpty() ? 0 : 1) : "flush count at "+step;
        }
    }
    void run(String[] samples) {
        assert vehicleAccess == ImpulseViewerAccess.ALLOWED : "compatible client not registered " + viewer;
        for(String key:List.of(
            "car.drive_setting.drive_mode",
            "car.drive_setting.steering_wheel_assist_mode",
            "car.drive_setting.esp_enable",
            "car.ev_setting.power_model_config",
            "car.ev_setting.power_reserve_config",
            "car.ev_setting.charge_soc_target_config",
            "car.ev_setting.energy_recovery_level",
            "car.ev.setting.pedal_control_enable",
            "car.hvac.power_mode",
            "car.hvac.fan_speed",
            "car.hvac.driver_temperature",
            "car.hvac.cycle_mode",
            "car.hvac.auto_enable",
            "car.hvac.anion_enable",
            "car.hvac.pass_temperature",
            "car.hvac.blower_mode",
            "car.hvac.sync_enable",
            "car.hvac.ac_enable",
            "car.hvac.front_defrost_enable",
            "car.hvac.rear_defrost_enable",
            "car.hvac.aqs_enable",
            "car.hvac.heating_enable",
            "car.hvac.setting.comfort_curve",
            "car.hvac.setting.auto_defrost_enable",
            "car.hvac.setting.limit_enable",
            "car.comfort_setting.driver_seat_ventilation_level",
            "car.comfort_setting.passenger_seat_ventilation_level",
            "app.impulse.max_ac_on_unlock",
            "app.impulse.seat_vent_with_ac")) check(key,"0",true,"0");
        for(String key:List.of(
            "toggle_doors_all",
            "toggle_door_fl",
            "toggle_door_fr",
            "toggle_door_rl",
            "toggle_door_rr",
            "toggle_windows",
            "toggle_window_fl",
            "toggle_window_fr",
            "toggle_window_rl",
            "toggle_window_rr",
            "toggle_trunk",
            "toggle_sunroof",
            "toggle_curtain",
            "open_windows",
            "close_windows",
            "open_sunroof",
            "close_sunroof",
            "open_curtain",
            "close_curtain")) {
            check(key,"",false,null);
            command(key,"1");
        }
        for(String key:List.of(
            "set_sunroof_level",
            "set_curtain_level")) {
            check(key,"000",false,"0");
            for(int n=0;n<=100;n++) check(key,String.valueOf(n),false,String.valueOf(n));
            for(String bad:new String[]{null,"","-1","101","1.0"," 5","+1","9999999999999"}) command(key,bad);
        }
        Set<String> declared = new HashSet<>(WRITABLE_CAR_KEYS);
        declared.addAll(VEHICLE_COMMANDS_WITHOUT_VALUE);
        declared.addAll(VEHICLE_LEVEL_COMMANDS);
        assert tested.equals(declared) : "Update the vehicle contract cases for the changed command list";
        command("car.unknown","0");
        command("not_a_command","");
        command("car.hvac.power_mode","0".repeat(65));
        assert sent.isEmpty();
        defer=true;
        command("car.hvac.power_mode","0");
        command("toggle_trunk","");
        assert queued.size()==2;
        vehicleSession++;
        queued.forEach(Runnable::run);
        assert sent.isEmpty() : "sent commands after a service change";
        defer=false;
        if(viewer.equals(ImpulseViewerAccess.PARALLEL)) {
            // The launcher can be visible before a compatible companion is installed.
            pm.mask=3;
            pm.installed=false;
            vehicleAccess=resolveVehicleChannels();
            assert vehicleAccess==ImpulseViewerAccess.UNAVAILABLE;
            pm.installed=true;
            pm.companion.metaData=null;
            for(ImpulseViewerAccess expected:List.of(ImpulseViewerAccess.LEGACY,ImpulseViewerAccess.SIGNATURE,
                    ImpulseViewerAccess.DATA_ONLY,ImpulseViewerAccess.BODY_ONLY,ImpulseViewerAccess.ALLOWED)) {
                pm.sameSigner=expected!=ImpulseViewerAccess.SIGNATURE;
                if(expected!=ImpulseViewerAccess.LEGACY) pm.companion.metaData=pm.companion;
                pm.protectedBody=expected==ImpulseViewerAccess.DATA_ONLY || expected==ImpulseViewerAccess.ALLOWED;
                pm.protectedData=expected==ImpulseViewerAccess.BODY_ONLY || expected==ImpulseViewerAccess.ALLOWED;
                permissionGranted=expected==ImpulseViewerAccess.ALLOWED;
                onLauncherPackageEvent(new Intent(Intent.ACTION_PACKAGE_ADDED).setPackage(DEST));
                take("com.haval.vehicle.REQUEST_SNAPSHOT");
                assert vehicleAccess==expected : "expected "+expected+", got "+vehicleAccess;
                command("open_windows","");
                if(expected.allows(false)) take(ACTION_VEHICLE_COMMAND);
                command("car.hvac.power_mode","1");
                if(expected.allows(true)) take(ACTION_UPDATE_CAR_DATA);
                assert sent.isEmpty() : "blocked channel dispatched after reconnect";
            }
            int beforeCalls=pm.calls;
            resumeVehicleChannels();
            assert pm.calls==beforeCalls : "duplicate startup query";
            permissionGranted=false;
            resumeVehicleChannels();
            assert vehicleAccess==ImpulseViewerAccess.NO_RECEIVERS : "cached grant survived revocation";
            take("com.haval.vehicle.REQUEST_SNAPSHOT");
            int blockedResets=resets;
            resumeVehicleChannels();
            assert resets==blockedResets && sent.isEmpty() : "unchanged denial reset the session";
            permissionGranted=true;
            resumeVehicleChannels();
            assert vehicleAccess==ImpulseViewerAccess.ALLOWED : "permission grant did not recover";
            take("com.haval.vehicle.REQUEST_SNAPSHOT");
            pm.protectedBody=pm.protectedData=permissionGranted=false;
            pm.mask=4; // Transient body lookup failure. No component change follows.
            onLauncherPackageEvent(new Intent(Intent.ACTION_PACKAGE_ADDED).setPackage(DEST));
            take("com.haval.vehicle.REQUEST_SNAPSHOT");
            assert vehicleAccess==ImpulseViewerAccess.DATA_ONLY;
            pm.mask=3;
            resumeVehicleChannels();
            assert vehicleAccess==ImpulseViewerAccess.ALLOWED : "lookup failure persisted after resume";
            take("com.haval.vehicle.REQUEST_SNAPSHOT");
            beforeCalls=pm.calls;
            resumeVehicleChannels();
            assert pm.calls==beforeCalls && sent.isEmpty() : "unnecessary healthy-session queries";
            packageWatchFailed=true;
            pm.sameSigner=false;
            resumeVehicleChannels();
            assert vehicleAccess==ImpulseViewerAccess.SIGNATURE;
            take("com.haval.vehicle.REQUEST_SNAPSHOT");
            pm.sameSigner=true;
            resumeVehicleChannels();
            assert vehicleAccess==ImpulseViewerAccess.ALLOWED;
            take("com.haval.vehicle.REQUEST_SNAPSHOT");
            // If package broadcasts were missed, both actions can still resolve
            // after replacement but point to a different receiver on resume.
            for(boolean body:new boolean[]{true,false}) {
                queueSession(declared);
                int before=resets;
                if(body) pm.bodyClass=".NewBody"; else pm.dataClass=".NewData";
                resumeVehicleChannels();
                flushSession();
                assert vehicleAccess==ImpulseViewerAccess.ALLOWED;
                assert sent.stream().noneMatch(i -> i.action.equals(ACTION_VEHICLE_COMMAND)
                        || i.action.equals(ACTION_UPDATE_CAR_DATA)) : "queued commands crossed receiver replacement";
                assert resets==before+1 && events.equals(List.of("sample=1"));
                take("com.haval.vehicle.REQUEST_SNAPSHOT");
                resumeVehicleChannels();
                assert resets==before+1 && sent.isEmpty() : "unchanged receiver reset session";
                check("open_windows","",false,null);
                check("car.hvac.power_mode","1",true,"1");
            }
            pm.bodyClass=".Body";
            pm.dataClass=".Data";
            onLauncherPackageEvent(new Intent(Intent.ACTION_PACKAGE_ADDED).setPackage(DEST));
            take("com.haval.vehicle.REQUEST_SNAPSHOT");
            packageWatchFailed=false;
            for(String[] changed:new String[][]{{DEST+".Body"},{DEST+".Data"},{DEST},
                    {DEST+".LauncherIcon",DEST+".Body"},{},null}) {
                queueSession(declared);
                int before=resets;
                Intent event=new Intent(Intent.ACTION_PACKAGE_CHANGED).setPackage(DEST);
                if(changed!=null) event.putExtra(Intent.EXTRA_CHANGED_COMPONENT_NAME_LIST,changed);
                onLauncherPackageEvent(event);
                flushSession();
                assert sent.stream().noneMatch(i -> i.action.equals(ACTION_VEHICLE_COMMAND)
                        || i.action.equals(ACTION_UPDATE_CAR_DATA)) : "stale broadcasts after receiver change "+Arrays.toString(changed);
                assert resets==before+1 : "missing panel reset after receiver change "+Arrays.toString(changed);
                assert events.equals(List.of("sample=1")) : "stale telemetry after receiver change "+events;
                take("com.haval.vehicle.REQUEST_SNAPSHOT");
                assert sent.isEmpty();
                receiveSignal("car.hvac.fan_speed","2");
                assert events.equals(List.of("sample=1","car.hvac.fan_speed=2")) : "lost new telemetry";
            }
            queueSession(declared);
            int before=resets;
            onLauncherPackageEvent(new Intent(Intent.ACTION_PACKAGE_CHANGED).setPackage(DEST)
                    .putExtra(Intent.EXTRA_CHANGED_COMPONENT_NAME_LIST,new String[]{DEST+".LauncherIcon"}));
            flushSession();
            assert resets==before : "unrelated component reset";
            assert events.equals(List.of("car.basic.outside_temp=1","sample=1")) : "lost current telemetry";
            assert sent.size()==declared.size() : "lost or duplicated requests after icon change";
            for(String key:declared) {
                Intent i=sent.remove(0);
                boolean data=WRITABLE_CAR_KEYS.contains(key);
                assert DEST.equals(i.pkg) && i.action.equals(data?ACTION_UPDATE_CAR_DATA:ACTION_VEHICLE_COMMAND);
                verifyPayload(i,key,data,VEHICLE_COMMANDS_WITHOUT_VALUE.contains(key)?null:"1");
            }
            queueSession(declared);
            onLauncherPackageEvent(new Intent(Intent.ACTION_PACKAGE_REMOVED).setPackage(DEST));
            onLauncherPackageEvent(new Intent(Intent.ACTION_PACKAGE_ADDED).setPackage(DEST));
            flushSession();
            assert resets==before+2 && events.equals(List.of("sample=1"));
            take("com.haval.vehicle.REQUEST_SNAPSHOT");
            for(int mask:new int[]{1,0,2,3}) {
                pm.mask=mask;
                onLauncherPackageEvent(new Intent(Intent.ACTION_PACKAGE_CHANGED).setPackage(DEST));
                take("com.haval.vehicle.REQUEST_SNAPSHOT");
                assert vehicleAccess.allows(true)==((mask&2)!=0);
                assert vehicleAccess.allows(false)==((mask&1)!=0);
            }
        }
        if(samples.length>0) {
            new ClimateWatch().sharedTemperature(true);
            new ClimateWatch().sharedTemperature(false);
            new ClimateWatch().seatLimitChanged();
            new ClimateWatch().combo(false);
            new ClimateWatch().combo(true);
            for (String toggle : List.of(NativePanelDrivingData.ESP_KEY, NativePanelDrivingData.PEDAL_KEY)) {
                ClimateWatch watch = new ClimateWatch();
                watch.rememberWrite(toggle, "0", false);
                assert !watch.confirmWrite(toggle, "true");
                assert watch.confirmWrite(toggle, "false") && watch.pending.isEmpty();
            }
            int climate=0;
            Set<String> dashboard = new HashSet<>(declared);
            dashboard.removeAll(Set.of("toggle_doors_all", "toggle_door_fl", "toggle_door_fr",
                    "toggle_door_rl", "toggle_door_rr", "toggle_windows", "toggle_sunroof", "toggle_curtain",
                    "car.hvac.heating_enable", "car.ev_setting.power_reserve_config", "car.ev_setting.charge_soc_target_config"));
            int firstPass = dashboard.size()*2;
            for(int i=0;i<firstPass;i+=2) {
                String key=samples[i], value=samples[i+1];
                assert dashboard.remove(key) : "Unexpected dashboard route " + key;
                if(NativePanelClimatePending.supports(key)) {
                    new ClimateWatch().run(key,value);
                    climate++;
                }
                check(key, value, WRITABLE_CAR_KEYS.contains(key), VEHICLE_COMMANDS_WITHOUT_VALUE.contains(key) ? null : value);
            }
            assert climate==20 : "Expected 20 climate and comfort controls";
            assert dashboard.isEmpty() : "Missing dashboard routes " + dashboard;
            for(int i=firstPass;i<samples.length;i+=2) {
                String key=samples[i], value=samples[i+1];
                assert declared.contains(key) : key;
                check(key, value, WRITABLE_CAR_KEYS.contains(key), VEHICLE_COMMANDS_WITHOUT_VALUE.contains(key) ? null : value);
            }
        }
        boolean parallel=viewer.equals(ImpulseViewerAccess.PARALLEL);
        for(int mask=0;mask<=13;mask++) {
            pm.mask=mask;
            pm.calls=0;
            vehicleAccess=ImpulseViewerAccess.ALLOWED;
            vehicleAccess=resolveVehicleChannels();
            for(String key:declared) {
                boolean data=WRITABLE_CAR_KEYS.contains(key);
                boolean noValue=VEHICLE_COMMANDS_WITHOUT_VALUE.contains(key);
                boolean available=!parallel || (mask<4 ? (mask & (data?2:1))!=0 : mask<9 ? data : !data);
                String value=noValue?"":"1";
                if(available) check(key,value,data,noValue?null:value);
                else {
                    notice=null;
                    nextControlNotice=0;
                    command(key,value);
                    assert notice!=null && !notice.isEmpty() : "no notice for " + key;
                    if(data) vehicle.setCarData(key,value);
                    else vehicle.invokeVehicleCommand(key,value);
                    assert sent.isEmpty() : "unavailable channel " + key + " mask=" + mask;
                }
            }
            assert pm.calls==(parallel?2:0) : "receiver query per touch";
        }
        for(ImpulseViewerAccess blocked : ImpulseViewerAccess.values()) {
            if(blocked.allows(true) || blocked.allows(false)) continue;
            vehicleAccess=blocked;
            for(String key:declared) command(key,VEHICLE_COMMANDS_WITHOUT_VALUE.contains(key)?"":"1");
            assert sent.isEmpty() : "write while blocked " + blocked;
        }
        vehicleAccess=ImpulseViewerAccess.ALLOWED; demo=true;
        for(String key:declared) command(key,VEHICLE_COMMANDS_WITHOUT_VALUE.contains(key)?"":"1");
        assert sent.isEmpty() : "DEMO sent a vehicle command";
        demo=false; events.clear();
        home=null;
        String passenger="car.hvac.pass_temperature", driver="car.hvac.driver_temperature";
        String sync="car.hvac.sync_enable", ready="car.basic.driving_ready_state";
        receiveSignal(ready,"1");
        receiveSignal(passenger,"18");
        receiveSignal(driver,"20");
        receiveSignal(sync,"1");
        receiveSignal(passenger,"23");
        assert new ArrayList<>(telemetryCache.keySet()).equals(List.of(ready,driver,sync,passenger))
                : "wrong boot replay order " + telemetryCache;
        assert telemetryCache.get(passenger).equals("23") && events.isEmpty();
        home=this;
        telemetryCache.clear();
        ${getName(snapshot)}("test");
        Intent request=take("com.haval.vehicle.REQUEST_SNAPSHOT");
        assert request.flags==0 : "snapshot must not compete with user commands";
        assert getPackageName().equals(request.extras.get("requester"));
        ${registration}
        ${publisher ? 'checkSnapshot(request);' : ''}
        for(String action:List.of("com.haval.vehicle.EVENT_CHANGED",DEST+".CAR_DATA_UPDATE")) {
            assert subscribed.contains(action);
            listener.onReceive(null,new Intent(action).putExtra("key","sample").putExtra("value","1"));
            listener.onReceive(null,new Intent(action).putExtra("key","sample"));
        }
        listener.onReceive(null,new Intent("other").putExtra("key","sample").putExtra("value","2"));
        for(String reserved:List.of("app.viewer.demo","app.viewer.climate_handoff")) {
            listener.onReceive(null,new Intent("com.haval.vehicle.EVENT_CHANGED").putExtra("key",reserved).putExtra("value","1"));
        }
        assert events.equals(List.of("sample=1","sample=1")) : events;
        String broadcast="com.haval.vehicle.EVENT_CHANGED";
        events.clear();
        Log.calibration.clear();
        debug=true;
        for (String key:List.of("app.navigation.directions","app.location.place","app.media.title",
                "car.basic.door_status","car.fake")) {
            listener.onReceive(null,new Intent(broadcast).putExtra("key",key).putExtra("value","private"));
        }
        listener.onReceive(null,new Intent(broadcast).putExtra("key","car.basic.door_status").putExtra("value","3"));
        assert events.size()==6 : "lost valid event";
        assert Log.calibration.size()==1 && Log.calibration.get(0).endsWith("key=car.basic.door_status value=3")
                : "sensitive telemetry logged or calibration lost";
        debug=false;
        events.clear();
        listener.onReceive(null,new Intent(broadcast).putExtra("key","k".repeat(257)).putExtra("value","1"));
        listener.onReceive(null,new Intent(broadcast).putExtra("key","sample").putExtra("value","x".repeat(65537)));
        listener.onReceive(null,new Intent(broadcast).putExtra("key","sample").putExtra("value",2));
        assert events.isEmpty() : "bad telemetry accepted";
        listener.onReceive(null,new Intent(broadcast).putExtra("key","k".repeat(256)).putExtra("value","x".repeat(65536)));
        assert events.size()==1 : "boundary telemetry dropped";
        events.clear();

        Set<String> climateInputs=new HashSet<>(declared);
        climateInputs.removeIf(key -> !NativePanelClimatePending.supports(key));
        climateInputs.add(NativePanelClimatePending.SEAT_LIMIT);
        for(String key:climateInputs) {
            events.clear();
            defer=true;
            post(() -> {
                assert events.equals(List.of("sample=1",key+"=1")) : "stale climate value before click "+key;
            });
            receiveSignal("sample","1");
            receiveSignal(key,"1");
            receiveSignal("sample","2");
            flushSession();
            assert events.equals(List.of("sample=1",key+"=1","sample=2"));
        }

        for(String key:List.of(NativePanelStatus.DOORS, NativePanelStatus.SUN, NativePanelStatus.SHADE)) {
            events.clear();
            defer=true;
            String sample=key.equals(NativePanelStatus.DOORS) ? "{0,0,0,0,0,1}" : "100";
            post(() -> {
                assert events.equals(List.of("sample=1",key+"="+sample)) : "stale opening before click "+key;
            });
            receiveSignal("sample","1");
            receiveSignal(key,sample);
            receiveSignal("sample","2");
            flushSession();
            assert events.size()==3 && events.get(2).equals("sample=2") : "lost trailing telemetry";
        }

        NativePanelStatus.checkQueuedGroupClick();
        // View.performClick is already queued when the receiver learns the new position.
        for(String action:subscribed) for(boolean batched:new boolean[]{false,true})
                for(String report:List.of("{2,1,1,1}", "{0,1,1,1}", "{3,1,1,1}", "{1,2,1,1}")) {
            String key=NativePanelStatus.WINDOWS;
            receiveSignal(key,"{1,1,1,1}");
            double[] shown=windows;
            events.clear();
            defer=true;
            post(() -> {
                if(NativePanelStatus.sameWindowAction(shown,windows,0)) command("toggle_window_fl","");
            });
            if(batched) receiveSignal("sample","2");
            listener.onReceive(null,new Intent(action).putExtra("key",key).putExtra("value",report));
            receiveSignal("sample","3");
            flushSession();
            if(report.equals("{1,2,1,1}")) verifyPayload(take(ACTION_VEHICLE_COMMAND),"toggle_window_fl",false,null);
            assert sent.isEmpty() : "window changed before queued click, stale toggle sent";
            List<String> expected=new ArrayList<>();
            if(batched) expected.add("sample=2");
            expected.add(key+"="+report);
            expected.add("sample=3");
            assert events.equals(expected) : "lost or reordered updates "+events;
        }

        snapshotDelays.clear();
        scheduleTelemetrySnapshotRequests();
        assert snapshotDelays.equals(List.of(4000L,15000L)) : "snapshot retry schedule "+snapshotDelays;
        take(ACTION_REQUEST_SNAPSHOT);
        flushSession();
        assert sent.size()==SNAPSHOT_RETRY_DELAYS_MS.length;
        assert sent.stream().allMatch(i -> ACTION_REQUEST_SNAPSHOT.equals(i.action));
        sent.clear();

        // A recreation can run between the touch and the main-thread broadcast.
        queueSession(declared);
        scheduleTelemetrySnapshotRequests();
        take(ACTION_REQUEST_SNAPSHOT);
        assert queued.size()==declared.size()+1+SNAPSHOT_RETRY_DELAYS_MS.length;
        releaseVehicleBridge();
        home=null;
        flushSession();
        assert sent.isEmpty() : "broadcasts after destruction: "+sent.size();
        assert events.isEmpty();
        vehicle.setCarData("car.hvac.power_mode","1");
        vehicle.invokeVehicleCommand("open_windows","");
        assert sent.isEmpty() : "released bridge still writable";
    }
    public static void main(String[] args) {
        new ClimateWatch().randomizedWrites();
        new Contract("com.havalh6.viewer").randomizedSessions();
        for (String viewer : List.of("com.havalh6.viewer","com.havalh6.impulsenative")) {
            ${publisher ? 'new Contract(viewer).startWithoutSnapshot();' : ''}
            new Contract(viewer).run(args);
        }
    }

    ${publisher ? `void startWithoutSnapshot() {
        ${registration}
        checkDelayedSnapshot();
    }` : ''}
}
`.replaceAll('@Override','').replaceAll('android.app.PendingIntent','PendingIntent');
const dir = mkdtempSync(join(tmpdir(), 'vehicle-intent-'));
try {
  const sources = ['ImpulseViewerAccess','TelemetryBatch','NativePanelData','NativePanelClimatePending'];
  for (const name of sources) writeFileSync(join(dir,name+'.java'),read(name));
  writeFileSync(join(dir,'Contract.java'),harness);
  const options = {cwd:dir,stdio:'inherit'};
  execFileSync('javac',['-proc:none','-d','.', ...sources.map(s => s+'.java'),'Contract.java',
    ...(publisher?.sources ?? [])],options);
  execFileSync('java',['-ea','-cp','.','com.havalh6.viewer.Contract',...samples,...additional.flat()],options);
  console.log(values.replay === undefined ? 'Replayed 39 dashboard commands in memory'
    : 'Matched and replayed 39 native commands against the recorded command sequence');
  console.log('Vehicle Intent contract passed');
} finally {
  rmSync(dir,{recursive:true,force:true});
}
