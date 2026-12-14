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
import java.util.ArrayDeque;
import java.nio.ByteBuffer;
import java.util.function.Consumer;
class RestoreTest {
    // Use the actual selection and completion methods. Queue I/O and replace
    // the GPU upload with a successful in-memory install for non-null data.
    static class Environments {
        enum AssetLoad { SUPERSEDED, INSTALLED, FAILED }
        final Object engine = new Object();
        boolean released;
        int environmentGeneration, environmentSettledGeneration, installations;
        String environment, installedEnvironment;
        final java.util.List<Integer> jobs = new java.util.ArrayList<>();
        void loadEnvironment() { jobs.add(++environmentGeneration); }
        boolean installEnvironment(java.nio.ByteBuffer data, boolean cube) { installations++; return true; }
        void finishEnvironmentRequest(AssetLoad result) {}
        void logRestore(String text) {}
        void requestFrame() {}
        ${method('void setEnvironment(',renderer)}
        ${method('private void finishEnvironment(',renderer)}

        void exercise(java.util.Random random) {
            for(int step=0;step<64 || !jobs.isEmpty();step++) {
                if(step==64) released=random.nextBoolean();
                if(step<64 && (jobs.isEmpty() || random.nextBoolean())) {
                    int before=environmentGeneration;
                    String previous=installedEnvironment;
                    setEnvironment("scene"+step);
                    assert environmentGeneration==before+1 && installedEnvironment==previous;
                    continue;
                }
                int id=jobs.remove(random.nextInt(jobs.size()));
                int generation=environmentGeneration, settled=environmentSettledGeneration;
                int before=installations;
                String previous=installedEnvironment, selected=environment;
                boolean success=random.nextBoolean();
                finishEnvironment(id,success ? java.nio.ByteBuffer.allocate(1) : null,false);
                if(released || id!=generation) {
                    assert environmentGeneration==generation && environmentSettledGeneration==settled;
                    assert environment==selected && installedEnvironment==previous && installations==before;
                } else if(!success && previous==null && !"dyad".equals(selected)) {
                    assert environmentGeneration==generation+1 && "dyad".equals(environment);
                    assert installedEnvironment==null && installations==before;
                } else {
                    assert environmentSettledGeneration==id && environmentGeneration==generation;
                    assert installations==before+(success ? 1 : 0);
                    assert installedEnvironment==(success ? selected : previous);
                }
            }
            assert released || environmentGeneration==environmentSettledGeneration;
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
        java.util.Random random=new java.util.Random(0x546371);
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
