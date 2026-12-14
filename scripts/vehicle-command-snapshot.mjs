// Supply a trusted local Companion source checkout. Compile its snapshot path
// with the launcher's wire test, substituting only the Android and vehicle APIs.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

export function companionSnapshot(root, containing) {
  const src = resolve(root, 'app/src/main/java/br/com/redesurftank/havalshisuku');
  const manager = readFileSync(resolve(src, 'managers/ServiceManager.java'), 'utf8');
  const select = (pattern) => {
    const matches = manager.match(pattern);
    assert.equal(matches?.length, 1, 'Cannot isolate Companion code for ' + pattern);
    return matches[0];
  };
  const methods = ['void dispatchAllData()', 'String[] getCombinedKeys()', 'void dispatchTelemetryOnly(',
    'void dispatchAppPreferences()', 'void dispatchSyntheticTelemetrySnapshot()'];
  return {
    sources: [resolve(src, 'models/CarConstants.java')],
    imports: 'import br.com.redesurftank.havalshisuku.models.CarConstants;',
    code: `
    // Exercise the request receiver, service fetch, public Intent and native listener.
    // A package-scoped internal broadcast must never be counted as a public reading.
    static class SnapshotPublisher {
        ${select(/public static final String ACTION_REQUEST_SNAPSHOT\s*=[^;]+;/g)}
        ${select(/public static final CarConstants\[\] DEFAULT_KEYS\s*=\s*\{[\s\S]*?\n    \};/g)}
        ${select(/public static final String APP_PREF_MAX_AC_ON_UNLOCK\s*=[\s\S]*?\n            \}\}\);/g)}
        ${methods.map(name => containing(manager, name)).join('\n')}

        static class App {
            static final App context = new App();
            static App getContext() { return context; }
            String getPackageName() { return DEST; }
            final List<Intent> publicSignals = new ArrayList<>();
            void sendBroadcast(Intent i) { if(i.pkg==null) publicSignals.add(i); }
        }
        static class Handler { void post(Runnable task) { task.run(); } }
        Handler backgroundHandler = new Handler();
        static class Input extends Context {
            IntentFilter actions;
            BroadcastReceiver callback;
            void registerReceiver(BroadcastReceiver callback,IntentFilter actions) {
                this.callback=callback;
                this.actions=actions;
            }
        }
        final Input context = new Input();
        SnapshotPublisher() {
            ${select(/IntentFilter snapshotFilter = new IntentFilter\(ACTION_REQUEST_SNAPSHOT\);[\s\S]*?\}, snapshotFilter\);/g)}
        }

        enum SharedPreferencesKeys {
            ENABLE_MAX_AC_ON_UNLOCK, ENABLE_SEAT_VENTILATION_ON_AC_ON, CAR_MONITOR_PROPERTIES;
            String getKey() { return name(); }
        }
        static class Preferences {
            boolean getBoolean(String key,boolean fallback) { return key.equals("ENABLE_MAX_AC_ON_UNLOCK"); }
            Set<String> getStringSet(String key,Set<String> fallback) { return fallback; }
        }
        final Preferences sharedPreferences = new Preferences();
        final Set<String> dynamicallyRegisteredKeys = new HashSet<>();
        static class IIntelligentVehicleControlService {
            final Map<String,String> readings=new HashMap<>();
            String[] fetchDatas(String[] keys) {
                return Arrays.stream(keys).map(readings::get).toArray(String[]::new);
            }
        }
        final IIntelligentVehicleControlService controlService=new IIntelligentVehicleControlService();
        boolean connected=true;
        boolean isControlServiceAlive(IIntelligentVehicleControlService service) { return connected && service!=null; }
        static class AndroidAutoTelemetryKeys {
            static final String API_VERSION="app.test.api", API_VERSION_VALUE="1";
            static final String[] SYNTHETIC_KEYS={};
        }
        final Map<String,String> dataCache=new HashMap<>();
        interface IDataChanged { void onDataChanged(String key,String value); }
        final List<IDataChanged> dataChangedListeners = new ArrayList<>();
        enum DisplayAppLauncher { INSTANCE; void onAndroidAutoCameraPreviewStatus(String value) {} }
        String normalizeTelemetryValue(String key,String value) { return value; }
        void maybePublishPowerFlow(String key) {}
    }

    void checkDelayedSnapshot() {
        SnapshotPublisher publisher=new SnapshotPublisher();
        List<Intent> signals=SnapshotPublisher.App.getContext().publicSignals;
        String ready="car.basic.driving_ready_state", glass="car.basic.window_status";
        assert queued.isEmpty() && signals.isEmpty() && events.isEmpty()
                : "cold queue="+queued.size()+" signals="+signals.size()+" events="+events;
        snapshotDelays.clear();
        scheduleTelemetrySnapshotRequests();
        assert snapshotDelays.equals(List.of(4000L,15000L)) : "snapshot retry schedule "+snapshotDelays;
        List<Runnable> retries=new ArrayList<>(queued);
        queued.clear();
        assert retries.size()==2;
        for (int step=0; step<3; step++) {
            if (step!=0) retries.get(step-1).run();
            Intent request=take(ACTION_REQUEST_SNAPSHOT);
            assert viewer.equals(request.getStringExtra("requester")) && request.flags==0;
            publisher.backgroundHandler=step==0 ? null : new SnapshotPublisher.Handler();
            publisher.connected=true;
            if(step==1) publisher.controlService.readings.put(ready,"1");
            if(step==2) publisher.controlService.readings.put(glass,"{1,2,3,1}");
            publisher.context.callback.onReceive(publisher.context,request);
            if (step==0) assert signals.isEmpty() : "published before handler was available";
            defer=true;
            for (Intent signal:signals)
                if (subscribed.contains(signal.action)) listener.onReceive(null,signal);
            flushSession();
            assert events.contains(ready+"=1") == (step>=1) : "late READY "+events;
            assert events.contains(glass+"={1,2,3,1}") == (step==2) : "late windows "+events;
            assert sent.isEmpty() : "snapshot recovery triggered a command";
            signals.clear();
            events.clear();
        }
        System.out.println("Delayed snapshot recovered on the third request: "+viewer);
    }

    void checkSnapshot(Intent request) {
        SnapshotPublisher publisher=new SnapshotPublisher();
        assert publisher.context.actions.contains(request.action);
        Map<String,String> readings=publisher.controlService.readings;
        // Unique payloads catch a transposition even when both keys survive.
        for (String key:new TreeSet<>(WRITABLE_CAR_KEYS))
            if(key.startsWith("car.")) readings.put(key,Integer.toString(101+readings.size()));
        readings.put("car.basic.window_status","{1,2,3,1}");
        readings.put("car.basic.door_status","{0,0,0,0,1,0}");
        readings.put("car.basic.sunroof_status","200");
        readings.put("car.basic.sunshade_status","20");
        readings.put("car.basic.driving_ready_state","1");
        assert readings.size()==32;
        Map<String,String> expected=new HashMap<>(readings);
        expected.put("app.impulse.max_ac_on_unlock","1");
        expected.put("app.impulse.seat_vent_with_ac","0");
        assert expected.keySet().containsAll(WRITABLE_CAR_KEYS);
        Set<String> watched=new HashSet<>(expected.keySet());
        List<Intent> publicSignals=SnapshotPublisher.App.getContext().publicSignals;
        publisher.backgroundHandler=null;
        publisher.context.callback.onReceive(publisher.context,request);
        assert publicSignals.isEmpty() : "Published without a handler";
        publisher.backgroundHandler=new SnapshotPublisher.Handler();
        publisher.connected=false;
        publisher.context.callback.onReceive(publisher.context,request);
        assert publicSignals.isEmpty() : "Published while disconnected";
        publisher.connected=true;
        for (boolean partial:List.of(false,true)) {
            if (partial) {
                readings.remove("car.basic.window_status");
                readings.put("car.basic.sunroof_status","");
                expected.remove("car.basic.window_status");
                expected.remove("car.basic.sunroof_status");
            }
            publicSignals.clear();
            publisher.context.callback.onReceive(publisher.context,request);
            defer=true;
            Map<String,String> emitted=new HashMap<>();
            for(Intent signal:publicSignals) {
                String key=signal.getStringExtra("key");
                if(watched.contains(key)) {
                    assert !emitted.containsKey(key) : "Duplicate publication "+key;
                    emitted.put(key,signal.getStringExtra("value"));
                }
                if(subscribed.contains(signal.action)) listener.onReceive(null,signal);
            }
            assert emitted.equals(expected) : "Unexpected publications "+emitted+" expected "+expected;
            flushSession();
            Map<String,String> received=new HashMap<>();
            for(String event:events) {
                String[] pair=event.split("=",2);
                if(!watched.contains(pair[0])) continue;
                assert !received.containsKey(pair[0]) : "Duplicate delivery "+pair[0];
                received.put(pair[0],pair[1]);
            }
            assert received.equals(expected) : "Unexpected delivery "+received+" expected "+expected;
            assert sent.isEmpty() : "Snapshot triggered vehicle commands";
            events.clear();
            telemetryCache.clear();
        }
        publicSignals.clear();
        System.out.println("Snapshot round trip: "+viewer+", 34 readings, null and empty values skipped");
    }
`,
  };
}
