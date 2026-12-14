package com.havalh6.viewer;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class NativeGraphWidgetTest {
    @Test public void newlyPlacedGraphsRetainTheirOwnLayoutAfterMovingAndRestoring() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("","","");
        for (int index=0; index<2; index++) {
            store.index = index;
            NativeDesktopStore.Widget graph = new NativeDesktopStore.Widget("graph", "graphs",
                    0, 0, NativeDesktopStore.SQUARE, null);
            store.active().widgets.clear();
            store.active().widgets.add(graph.at(1,0,NativeDesktopStore.SQUARE));
            graph.extra.put("graph",new JSONObject().put("cols",index+1));
        }
        NativeDesktopStore reloaded = new NativeDesktopStore(store.nativeSnapshot(),"","");
        for (int index=0; index<2; index++) {
            reloaded.index = index;
            NativeDesktopStore.Widget graph = reloaded.active().widgets.get(0);
            assertEquals("graphs", graph.type);
            assertEquals(index+1, graph.extra.getJSONObject("graph").getInt("cols"));
        }
    }

    @Test public void editorAndWidgetKeepTheRandomPresetUntilAnExplicitShuffleOrTrackChange() throws Exception {
        NativePanelGraphs.Data data = new NativePanelGraphs.Data();
        NativeDesktopStore.Widget widget = new NativeDesktopStore.Widget("graph", "graphs", 0, 0,
                NativeDesktopStore.SQUARE, null);
        NativePanelGraphsViz.Preset desktop = data.visualizerPreset(widget, 0);
        int random = 15, original = desktop.resolve(random, "first track");

        widget.extra.put("graph", new JSONObject().put("cols", 2));
        NativePanelGraphsViz.Preset editor = data.visualizerPreset(widget.at(1, 0, NativeDesktopStore.SQUARE), 0);
        assertSame(desktop, editor);
        assertNotSame(desktop, data.visualizerPreset(widget, 1));
        NativeDesktopStore.Widget another = new NativeDesktopStore.Widget("other", "graphs", 0, 0,
                NativeDesktopStore.SQUARE, null);
        assertNotSame(desktop, data.visualizerPreset(another, 0));
        assertEquals(original, editor.resolve(random, "first track"));

        editor.reshuffle("first track");
        int shuffled = desktop.resolve(random, "first track");
        assertNotEquals(original, shuffled);
        assertEquals(shuffled, editor.resolve(random, "first track"));
        int nextTrack = desktop.resolve(random, "second track");
        assertNotEquals(shuffled, nextTrack);
        assertEquals(nextTrack, editor.resolve(random, "second track"));
    }
}
