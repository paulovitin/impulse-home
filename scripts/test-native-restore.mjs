// Exercise the TextureView handoff with a deterministic UI queue. A real
// traversal cannot reliably be paused between posting and running a callback.
import {execFileSync} from 'node:child_process';
import {mkdtempSync, readFileSync, rmSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';

const scene = name => readFileSync('app/src/main/java/com/havalh6/viewer/' + name + '.java', 'utf8');
const view = scene('NativeSceneView'), renderer = scene('NativeSceneRenderer');
function method(signature, source = view) {
    const start = source.indexOf('    ' + signature);
    const end = source.indexOf('\n    }', start);
    if (start < 0 || end < 0) throw Error('Missing method ' + signature);
    return source.slice(start, end + 6);
}

const java = `
import java.io.*;
import java.util.ArrayDeque;
import java.nio.ByteBuffer;
import java.util.function.Consumer;
class RestoreTest {
    // Keep the real Request, replacing only its renderer-specific field types.
    // No native handles or non-public Filament constructors are needed.
    static class FilamentAsset {}
    static class FilamentInstance {}
    static class NativeSceneAssets {}
    static class NativeSceneGroundShadow { static class Profile {} }
    static class NativeRimFit { static class WheelProfile {} }
    enum AssetLoad { INSTALLED, FAILED }
    ${method('static final class Request {', renderer)}
    static void checkOwnership() {
        Request first = new Request(0, "first.glb", false);
        Request replacement = new Request(0, "second.glb", false);
        FilamentAsset a = new FilamentAsset(), b = new FilamentAsset();
        first.asset = a;
        replacement.asset = b;
        first.cancelled = true;
        assert first.takeAsset() == a;
        assert first.takeAsset() == null : "cancelled twice";
        assert replacement.asset == b : "discarded replacement";
        assert replacement.takeAsset() == b;
        assert replacement.takeAsset() == null : "cleanup took committed asset";
    }

    // Use the actual selection and completion methods. Queue I/O and replace
    // the GPU upload with a successful in-memory install for non-null data.
    static class Environments {
        enum AssetLoad { SUPERSEDED, INSTALLED, FAILED }
        final Object engine = new Object();
        boolean released;
        int installations;
        final Environments mainHandler = this;
        final ArrayDeque<Runnable> callbacks = new ArrayDeque<>();
        void post(Runnable task) { callbacks.add(task); }
        final Environments handler = this;
        final java.util.concurrent.Executor environmentIo = Runnable::run;
        static final String TAG = "test";
        static class Log { static void w(String tag,String text) {} }
        static class NativeSceneAssets {
            static ByteBuffer readImportedEnvironment(InputStream input) throws IOException {
                if(input.read()<0) throw new IOException("empty input");
                return ByteBuffer.allocate(1);
            }
        }
        boolean initialize() { return !released; }
        void ensureHdrUtils() {}
        ${method('interface InputSource',renderer)}
        ${renderer.match(/private enum EnvironmentPhase [^\n]+/)[0]}
        ${method('private final class EnvironmentLoad',renderer)}
        ${renderer.match(/private volatile EnvironmentLoad environment = [^;]+;/)[0]}
        final java.util.List<EnvironmentLoad> jobs = new java.util.ArrayList<>();
        void loadEnvironment() { jobs.add(beginEnvironment()); }
        boolean installEnvironment(java.nio.ByteBuffer data, boolean cube) { installations++; return true; }
        void logRestore(String text) {}
        void requestFrame() {}
        ${method('private void selectEnvironment(',renderer)}
        ${method('private EnvironmentLoad beginEnvironment(',renderer)}
        ${method('void setEnvironment(',renderer)}
        ${method('void setCustomHdri(',renderer)}
        ${method('private void finishEnvironment(',renderer)}

        void streamFailure(boolean empty) {
            var results = new java.util.ArrayList<AssetLoad>();
            setCustomHdri("stream", () -> new ByteArrayInputStream(new byte[empty ? 0 : 1]) {
                @Override public void close() throws IOException { throw new IOException("close failed"); }
            }, results::add);
            assert callbacks.size()==1 : "one stream produced "+callbacks.size()+" replies";
            while(!callbacks.isEmpty()) callbacks.remove().run();
            assert results.equals(java.util.List.of(empty ? AssetLoad.FAILED : AssetLoad.INSTALLED));
            assert installations==(empty ? 0 : 1);
        }

        void sameName() {
            var results = new java.util.ArrayList<AssetLoad>();
            selectEnvironment("import", results::add);
            var first = beginEnvironment();
            selectEnvironment("import", results::add);
            var second = beginEnvironment();
            finishEnvironment(first,ByteBuffer.allocate(1),false);
            assert installations==0 && callbacks.size()==1;
            finishEnvironment(second,ByteBuffer.allocate(1),false);
            assert callbacks.size()==2;
            while(!callbacks.isEmpty()) callbacks.remove().run();
            assert results.equals(java.util.List.of(AssetLoad.SUPERSEDED, AssetLoad.INSTALLED));
            boolean duplicate=false;
            try { finishEnvironment(second,ByteBuffer.allocate(1),false); }
            catch (AssertionError expected) { duplicate=true; }
            assert duplicate && installations==1 && callbacks.isEmpty();
        }

        void exercise(java.util.Random random) {
            for(int step=0;step<64 || !jobs.isEmpty();step++) {
                if(step==64 && random.nextBoolean()) {
                    released=true;
                    environment.transition(EnvironmentPhase.SUPERSEDED);
                }
                if(step<64 && (jobs.isEmpty() || random.nextBoolean())) {
                    var before=environment;
                    String previous=environment.installed;
                    setEnvironment("scene"+step);
                    assert environment!=before && environment.installed==previous;
                    assert before.phase==EnvironmentPhase.SUPERSEDED && environment.phase==EnvironmentPhase.LOADING;
                    continue;
                }
                var id=jobs.remove(random.nextInt(jobs.size()));
                var generation=environment;
                var phase=environment.phase;
                int before=installations;
                String previous=environment.installed, selected=environment.selected;
                boolean success=random.nextBoolean();
                finishEnvironment(id,success ? java.nio.ByteBuffer.allocate(1) : null,false);
                if(released || id!=generation) {
                    assert environment==generation && environment.phase==phase;
                    assert environment.selected==selected && environment.installed==previous && installations==before;
                } else if(!success && previous==null && !"dyad".equals(selected)) {
                    assert environment!=generation && "dyad".equals(environment.selected);
                    assert environment.installed==null && installations==before;
                    assert environment.phase==EnvironmentPhase.LOADING;
                } else {
                    assert environment==generation;
                    assert environment.phase==(success ? EnvironmentPhase.INSTALLED : EnvironmentPhase.FAILED);
                    assert installations==before+(success ? 1 : 0);
                    assert environment.installed==(success ? selected : previous);
                    if(!success && previous!=null) assert environment.selected==previous;
                }
            }
            assert released || environment.phase!=EnvironmentPhase.LOADING;
        }
    }
    boolean resumed=true, sceneVisible=true, released, restoreLayerHidden=true, groundWarmupRequested=true;
    static final int VISIBLE=0;
    int visibility=VISIBLE;
    int getWindowVisibility() { return visibility; }
    int postedRestoreRequest, displayedRestoreRequest, restoreRequest=1, callbacks, displayed;
    long displayedTimestamp, firstRestoreUpdate, lastRestoreUpdate;
    float[] displayedPose=new float[11];
    String encodedDisplayedPose;
    Runnable onRestoredFrame=()->callbacks++, checkRestoredTexture;
    ArrayDeque<Runnable> queue=new ArrayDeque<>();
    RestoreTest mainHandler=this;
    void post(Runnable task) { queue.add(task); }
    void drain() { while (!queue.isEmpty()) queue.remove().run(); }
    void removeCallbacks(Runnable task) { queue.remove(task); }
    void updateLayerPaint() {}
    NativeSceneRenderer renderer=new NativeSceneRenderer();
    class NativeSceneRenderer {
        NativeSceneRenderer presentedFrames=this;
        int copyPose(long timestamp, float[] frame) { return timestamp==99 ? -1 : 1; }
        void prepareGroundMaterial() {}
        void restoreDisplayed(int request) { assert request==1; displayed++; }
    }
    void submit(Consumer<NativeSceneRenderer> action) { action.accept(renderer); }
    static class android { static class util { static class Log { static void i(String t,String m) {} } } }

    ${method('private boolean sceneRunning(')}
    ${method('private boolean rememberDisplayedFrame(')}
    ${method('private void clearDisplayedPose(')}
    ${method('private void finishRestore(')}
    ${method('void cancelRestore(')}

    void verify(String interruption) {
        assert !rememberDisplayedFrame(99,true) && queue.isEmpty();
        assert rememberDisplayedFrame(1,false) && queue.isEmpty();
        rememberDisplayedFrame(1,true);
        rememberDisplayedFrame(1,true);
        assert queue.size()==1;
        switch (interruption) {
            case "pause" -> resumed=false;
            case "destroy" -> clearDisplayedPose();
            case "hide" -> sceneVisible=false;
            case "background" -> visibility=8;
            case "cancel" -> cancelRestore();
            case "release" -> released=true;
            case "replace" -> restoreRequest=2;
        }
        drain();
        if (interruption.equals("normal")) {
            assert callbacks==1 && displayed==1 && !restoreLayerHidden;
            return;
        }
        assert callbacks==0 : interruption+" exposed the scene before it was ready";
        if (released || restoreRequest!=1) return;
        assert displayed==0 && restoreLayerHidden;
        sceneVisible=resumed=true;
        visibility=VISIBLE;
        rememberDisplayedFrame(2,true);
        drain();
        rememberDisplayedFrame(3,true);
        drain();
        assert callbacks==1 && displayed==1 && !restoreLayerHidden : interruption;
    }
    public static void main(String[] args) {
        checkOwnership();
        java.util.Random random=new java.util.Random(0x546371);
        new Environments().sameName();
        new Environments().streamFailure(false);
        new Environments().streamFailure(true);
        for(int run=0;run<100;run++) new Environments().exercise(random);
        for (String mode : new String[]{"normal","pause","destroy","hide","background","cancel","release","replace"})
            new RestoreTest().verify(mode);
    }
}
`;
const dir = mkdtempSync(join(tmpdir(), 'native-restore-'));
try {
    const file = join(dir, 'RestoreTest.java');
    writeFileSync(file, java);
    execFileSync('java', ['-ea', file], {stdio:'inherit'});
} finally {
    rmSync(dir, {recursive:true, force:true});
}
