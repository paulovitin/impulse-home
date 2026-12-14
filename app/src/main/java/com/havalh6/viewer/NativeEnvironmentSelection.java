package com.havalh6.viewer;

import org.json.JSONObject;

import java.util.function.BiConsumer;

/** The active environment affects the scene. The most recent import survives preset changes. */
final class NativeEnvironmentSelection {
    private static final String ACTIVE = "hdriKey";
    private static final String IMPORTED = "nativeImportedHdri";
    private final JSONObject options;
    private final BiConsumer<String,String> save;
    private int revision;
    private boolean loading;

    NativeEnvironmentSelection(JSONObject options, BiConsumer<String,String> save) {
        this.options = options;
        this.save = save;
    }

    String active() { return options.optString(ACTIVE,"dyad"); }

    String imported() {
        // Before the second key existed, the URI lived only in hdriKey.
        String uri = active().startsWith("content://") ? active() : options.optString(IMPORTED,"");
        return uri.startsWith("content://") ? uri : "";
    }

    void cancel() {
        loading = false;
    }

    void preset(String key) {
        cancel();
        if (active().startsWith("content://")) save.accept(IMPORTED,active());
        save.accept(ACTIVE,key);
    }

    int begin() {
        loading = true;
        return ++revision;
    }

    boolean loading() { return loading; }
    boolean current(int request) { return loading && revision==request; }

    // A renderer completion can already be queued on the main thread when a preset is tapped.
    boolean complete(int request,String uri,boolean installed) {
        if (!current(request)) return false;
        loading = false;
        if (installed) {
            save.accept(IMPORTED,uri);
            save.accept(ACTIVE,uri);
        } else if (uri.equals(active())) {
            // A restored URI may no longer be readable. Leave it available for a later retry.
            preset("dyad");
        }
        return true;
    }
}
