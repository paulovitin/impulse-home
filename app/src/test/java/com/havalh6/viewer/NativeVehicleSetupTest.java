package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NativeVehicleSetupTest {
    @Test public void dockCycleFromEachSavedTrimMatchesTheWebShortcut() {
        assertEquals("gt", NativeVehicleSetup.nextTrim("phev34"));
        assertEquals("hev", NativeVehicleSetup.nextTrim("gt"));
        assertEquals("phev19", NativeVehicleSetup.nextTrim("hev"));
        assertEquals("phev34", NativeVehicleSetup.nextTrim("phev19"));
        assertEquals("phev34", NativeVehicleSetup.nextTrim("unknown"));
    }

    @Test public void dockDistinguishesBothPhevVariantsAndSetupKeepsItsOriginalLabel() {
        assertEquals("PHEV34", NativeVehicleSetup.dockLabel("phev34"));
        assertEquals("GT", NativeVehicleSetup.dockLabel("gt"));
        assertEquals("HEV", NativeVehicleSetup.dockLabel("hev"));
        assertEquals("PHEV19", NativeVehicleSetup.dockLabel("phev19"));
        assertEquals("H6 PHEV", NativeVehicleSetup.modelName("phev34"));
    }

    @Test public void frontAndRearUseTheirOwnPlateSupports() {
        // World spans from the GLB POSITION bounds, including the HEV trunk parent scale.
        assertEquals(.4600195f, NativePlate.width(.48938245f), .000001f);
        assertEquals(.41453294f, NativePlate.width(.44099249f), .000001f);
        assertEquals(.4117946f, NativePlate.width(.43807937f), .000001f);
        assertEquals(.4041945f, NativePlate.width(.42999415f), .000001f);
    }

    @Test public void plateHintSeparatesTraditionalAndMercosulFormatsFromIncompleteText() {
        assertEquals("PADRÃO MERCOSUL",NativeVehicleSetup.plateHint("ABC1D23",true));
        assertEquals("FORMATO ANTIGO",NativeVehicleSetup.plateHint("ABC1234",true));
        assertEquals("INCOMPLETA",NativeVehicleSetup.plateHint("AB1",true));
        assertEquals("INCOMPLETA",NativeVehicleSetup.plateHint("1234567",true));
    }

    @Test public void blankPlateDiffersFromTheNoPlateOption() {
        assertEquals("OPCIONAL",NativeVehicleSetup.plateHint("",true));
        assertEquals("SEM PLACA",NativeVehicleSetup.plateHint("",false));
        assertEquals("SEM PLACA",NativeVehicleSetup.plateHint("ABC1D23",false));
    }

    @Test public void editingPlateFitsTheHeadUnitPanelAndLeavesRoomForBothControls() {
        assertEquals(210,NativeVehicleSetup.editingPreviewWidth(680));
        assertEquals(168,NativeVehicleSetup.editingPreviewWidth(500));
        assertEquals(96,NativeVehicleSetup.editingPreviewWidth(400));
    }
}
