package com.havalh6.viewer;

import com.google.android.filament.Engine;
import com.google.android.filament.gltfio.FilamentAsset;

import org.junit.Test;

import java.lang.reflect.Constructor;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class NativeSceneLoadOwnershipTest {
    @Test public void committedAssetCannotBeTakenByFailureCleanup() throws ReflectiveOperationException {
        NativeSceneRenderer.Request request = new NativeSceneRenderer.Request(0, "candidate.glb", false);
        FilamentAsset candidate = placeholderAsset();
        request.asset = candidate;

        assertSame(candidate, request.takeAsset());
        assertNull(request.takeAsset());
    }

    @Test public void cancelledRequestCannotDiscardItsReplacement() throws ReflectiveOperationException {
        NativeSceneRenderer.Request cancelled = new NativeSceneRenderer.Request(0, "first.glb", false);
        NativeSceneRenderer.Request replacement = new NativeSceneRenderer.Request(0, "second.glb", false);
        FilamentAsset first = placeholderAsset();
        FilamentAsset second = placeholderAsset();
        cancelled.asset = first;
        replacement.asset = second;

        assertSame(first, cancelled.takeAsset());
        assertNull(cancelled.takeAsset());
        assertSame(second, replacement.asset);
    }

    private static FilamentAsset placeholderAsset() throws ReflectiveOperationException {
        // Ownership does not invoke Filament. A wrapper with a zero pointer keeps this a JVM test.
        Constructor<FilamentAsset> constructor = FilamentAsset.class.getDeclaredConstructor(Engine.class, long.class);
        constructor.setAccessible(true);
        return constructor.newInstance(null, 0L);
    }
}
