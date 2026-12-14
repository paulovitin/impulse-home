package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NativeWheelSettingsTest {
    @Test public void factoryRimsKeepTheSmallerCatalogDefault() {
        for (String key : new String[]{"stock","haval_gt","haval_hev","haval_phev","haval_phev19"}) {
            assertEquals(19,NativeWheelSettings.defaultDiameter(key));
        }
    }

    @Test public void aftermarketRimsDefaultToTwentyOneInches() {
        assertEquals(21,NativeWheelSettings.defaultDiameter("audi_rs5"));
    }

    @Test public void importedDocumentsDefaultToTwentyOneInchesEvenWithAFactoryFileName() {
        assertEquals(21,NativeWheelSettings.defaultDiameter("content://test/document/haval_gt.glb"));
    }

    @Test public void heightTravelMatchesTheWebSliderInTwoMillimeterSteps() {
        assertEquals(-40,NativeWheelSettings.heightMm(0));
        assertEquals(60,NativeWheelSettings.heightMm(NativeWheelSettings.MAX_HEIGHT_STEP));
        assertEquals(20,NativeWheelSettings.heightStep(0));
        assertEquals(0,NativeWheelSettings.heightStep(-.09f));
        assertEquals(50,NativeWheelSettings.heightStep(.09f));
        for (int step=0;step<=NativeWheelSettings.MAX_HEIGHT_STEP;step++) {
            float meters = NativeWheelSettings.heightMeters(step);
            assertEquals(-40+step*2,Math.round(meters*1000));
            assertEquals(step,NativeWheelSettings.heightStep(meters));
        }
    }

    @Test public void factoryWheelFollowsTheTargetTrimAndDefaultsToNineteenInches() {
        NativeWheelSettings.Selection source = new NativeWheelSettings.Selection("stock",22);
        assertSelection("stock",19,source.forOtherTrim("",Float.NaN));
        assertSelection("stock",19,source.forOtherTrim("stock",Float.NaN));
        assertSelection("stock",20,source.forOtherTrim("stock",20));
        assertSelection("stock",22,source);
        assertSelection("stock",19,new NativeWheelSettings.Selection("null",Float.NaN));
    }

    @Test public void deliberateWheelAndManualDiameterTravelTogetherUntilThereIsAnExplicitTargetChoice() {
        NativeWheelSettings.Selection uploaded = new NativeWheelSettings.Selection("content://test/document/wheel",22);
        assertSelection("content://test/document/wheel",22,uploaded.forOtherTrim("",Float.NaN));
        NativeWheelSettings.Selection catalog = new NativeWheelSettings.Selection("audi_rs5",20);
        assertSelection("audi_rs5",20,catalog.forOtherTrim("",Float.NaN));
        assertSelection("audi_rs5",20,catalog.forOtherTrim("audi_rs5",Float.NaN));
        assertSelection("haval_phev",19,catalog.forOtherTrim("haval_phev",Float.NaN));
        assertSelection("stock",21,catalog.forOtherTrim("stock",21));
        assertSelection("bmw_19",19,catalog.forOtherTrim("bmw_19",19));
    }

    @Test public void installationUsesTheDefaultUnlessTheUserResizedWhileItWasLoading() {
        assertEquals(21,NativeWheelSettings.diameterOnInstall("audi_rs5",19,false),0);
        assertEquals(22,NativeWheelSettings.diameterOnInstall("audi_rs5",22,true),0);
        assertEquals(19,NativeWheelSettings.diameterOnInstall("stock",22,false),0);
        assertEquals(20,NativeWheelSettings.diameterOnInstall("stock",20,true),0);
    }

    private static void assertSelection(String key,int diameter,NativeWheelSettings.Selection selection) {
        assertEquals(key,selection.wheel);
        assertEquals(diameter,selection.diameter,0);
    }
}
