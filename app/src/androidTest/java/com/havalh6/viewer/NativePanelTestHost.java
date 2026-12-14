package com.havalh6.viewer;

/**
 * Recorders live in a separate test APK. Keep the permission methods here so
 * they never call an interface implementation removed by R8 in the launcher.
 */
abstract class NativePanelTestHost implements NativePanels.Host {
    @Override public boolean requestVehicleControl() { return true; }
    @Override public boolean requestCarDataWrite() { return requestVehicleControl(); }
}
