package com.havalh6.viewer;

import org.junit.Test;
import static org.junit.Assert.*;

public class NativeEnvironmentSelectionTest {
    private static final String HDR = "content://demo/documents/sky.hdr";

    private static NativeEnvironmentSelection selection(NativeDesktopStore store) {
        return new NativeEnvironmentSelection(store.options,
                (key,value) -> NativeDesktopStore.put(store.options,key,value));
    }

    @Test public void importSurvivesPresetAndRestartWithoutSelectingBeforeValidation() {
        NativeDesktopStore store = new NativeDesktopStore("","","");
        NativeEnvironmentSelection state = selection(store);
        assertEquals("",state.imported());
        int request = state.begin();
        assertEquals("dyad",state.active());
        assertTrue(state.complete(request,HDR,true));
        state.preset("venice");
        state = selection(new NativeDesktopStore(store.nativeSnapshot(),"",""));
        assertEquals(HDR,state.imported());
        request = state.begin();
        assertTrue(state.loading());
        assertEquals("venice",state.active());
        assertTrue(state.complete(request,HDR,true));
        assertEquals(HDR,state.active());
        assertFalse(state.loading());
    }

    @Test public void unreadableLegacyImportFallsBackAndFailedRetryPreservesPreset() {
        NativeDesktopStore store = new NativeDesktopStore("","","");
        NativeDesktopStore.put(store.options,"hdriKey",HDR);
        NativeEnvironmentSelection state = selection(store);
        assertEquals(HDR,state.imported());
        assertTrue(state.complete(state.begin(),HDR,false));
        assertEquals("dyad",state.active());
        assertEquals(HDR,state.imported());
        state.preset("studio");
        assertTrue(state.complete(state.begin(),HDR,false));
        assertEquals("studio",state.active());
        assertEquals(HDR,state.imported());
        assertFalse(state.loading());
    }

    @Test public void lateSuccessCannotDisplaceNewerPresetOrReplaceImportedFile() {
        NativeDesktopStore store = new NativeDesktopStore("","","");
        NativeDesktopStore.put(store.options,"hdriKey",HDR);
        NativeEnvironmentSelection state = selection(store);
        state.preset("quarry");
        int first = state.begin();
        int next = state.begin();
        assertFalse(state.complete(first,HDR,true));
        assertTrue(state.loading());
        state.preset("studio");
        assertFalse(state.complete(next,"content://demo/new.hdr",true));
        assertEquals("studio",state.active());
        assertEquals(HDR,state.imported());
        assertFalse(state.loading());
    }
}
