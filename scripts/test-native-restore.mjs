// Exercise the TextureView handoff with a deterministic UI queue. A real
// traversal cannot reliably be paused between posting and running a callback.
import {execFileSync} from 'node:child_process';
import {mkdtempSync, readFileSync, rmSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';

const source = readFileSync('app/src/main/java/com/havalh6/viewer/NativeSceneView.java', 'utf8');
function method(signature) {
    const start = source.indexOf('    ' + signature);
    const end = source.indexOf('\n    }', start);
    if (start < 0 || end < 0) throw Error('Missing NativeSceneView method ' + signature);
    return source.slice(start, end + 6);
}

const java = `
import java.util.ArrayDeque;
import java.util.function.Consumer;
class RestoreTest {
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
