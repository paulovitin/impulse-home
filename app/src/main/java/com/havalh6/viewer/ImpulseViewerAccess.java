package com.havalh6.viewer;

/** Impulse checks the Android package that created the caller token. Public signals
 * and local previews do not require a registered identity. */
enum ImpulseViewerAccess {
    ALLOWED(""),
    BODY_ONLY("O receptor de ajustes do Impulse está indisponível."),
    DATA_ONLY("O receptor de comandos de carroceria do Impulse está indisponível."),
    NO_RECEIVERS("Os receptores de comandos do Impulse estão indisponíveis."),
    PREVIEW("Use o Impulse Launcher original para controlar o veículo."),
    UNAVAILABLE("O serviço Impulse está ausente ou desativado."),
    LEGACY("Atualize o Impulse para usar os controles do app nativo."),
    SIGNATURE("O Impulse e o app nativo precisam da mesma assinatura.");

    static final String PARALLEL = "com.havalh6.impulsenative";
    static final String CAPABILITY = "impulse.native.commands";
    final String message;

    ImpulseViewerAccess(String message) { this.message = message; }

    static ImpulseViewerAccess channels(boolean body, boolean data) {
        if (body) return data ? ALLOWED : BODY_ONLY;
        return data ? DATA_ONLY : NO_RECEIVERS;
    }

    boolean allows(boolean data) {
        return this == ALLOWED || this == (data ? DATA_ONLY : BODY_ONLY);
    }

    boolean needsRefreshOnResume(String viewer, boolean packageWatchFailed, boolean protectedReceiver) {
        if (!registered(viewer) && !PARALLEL.equals(viewer)) return false;
        return packageWatchFailed || protectedReceiver || this != ALLOWED;
    }

    static boolean registered(String packageName) {
        return "com.havalh6.viewer".equals(packageName);
    }

    static ImpulseViewerAccess check(String viewer, boolean enabled, int version, boolean sameSigner) {
        if (registered(viewer)) return enabled ? ALLOWED : UNAVAILABLE;
        if (!PARALLEL.equals(viewer)) return PREVIEW;
        if (!enabled) return UNAVAILABLE;
        if (version < 1) return LEGACY;
        return sameSigner ? ALLOWED : SIGNATURE;
    }
}
