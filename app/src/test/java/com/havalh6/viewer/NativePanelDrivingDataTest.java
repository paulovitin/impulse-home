package com.havalh6.viewer;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static com.havalh6.viewer.NativePanelDrivingData.Group;
import static org.junit.Assert.*;

public class NativePanelDrivingDataTest {
    @Test public void drivingReadyMatchesTheCaseSensitiveWebFlagAndFirstField() {
        for (String value : Arrays.asList("1", "true", " { 1,0 } ", "{true}", "{ true ,0}")) {
            assertTrue(value, NativePanelDrivingData.ready(value));
        }
        for (String value : Arrays.asList(null, "", "0", "2", "1.0", "TRUE", "True", "{TRUE,0}", "{0,1}", "{}")) {
            assertFalse(value, NativePanelDrivingData.ready(value));
        }
    }

    @Test public void modeChangesRequireTwoDistinctKnownSelections() {
        for (Group group : new Group[]{Group.DRIVE, Group.ENERGY, Group.RECOVERY, Group.STEERING}) {
            assertTrue(NativePanelDrivingData.modeChanged(group.key, "0", "1.0"));
            assertFalse(NativePanelDrivingData.modeChanged(group.key, "0", "0.0"));
            assertFalse(NativePanelDrivingData.modeChanged(group.key, "0", "-1"));
            assertFalse(NativePanelDrivingData.modeChanged(group.key, "", "1"));
        }
        assertFalse(NativePanelDrivingData.modeChanged(NativePanelDrivingData.ESP_KEY, "0", "1"));
        assertFalse(NativePanelDrivingData.modeChanged(NativePanelDrivingData.PEDAL_KEY, "1", "0"));
    }

    @Test public void onlyTheRequestedModeReplacesItsRailInstructionUntilConfirmation() {
        String idle = "Clique no ícone para alternar e no texto para abrir o painel";
        assertEquals("Alterando o modo de condução...", Group.DRIVE.railHint(true, false));
        assertEquals("Alterando o modo de energia...", Group.ENERGY.railHint(true, false));
        assertEquals("Alterando o modo de recuperação...", Group.RECOVERY.railHint(true, false));
        assertEquals(Group.RECOVERY.railHint(true, false), Group.RECOVERY.railHint(false, true));
        assertEquals(idle, Group.RECOVERY.railHint(false, false));
        assertEquals(idle, Group.DRIVE.railHint(false, true));
        assertEquals(idle, Group.ENERGY.railHint(false, true));
    }

    @Test public void railRecoveryExplainsBothPedalStatesUnlessVehicleIsUnavailable() {
        assertEquals("SEGURE PARA ONE PEDAL", Group.RECOVERY.railMetric(true, false));
        assertEquals("TOQUE NO ÍCONE PARA VOLTAR AO NÍVEL", Group.RECOVERY.railMetric(true, true));
        for (Group group : new Group[]{Group.DRIVE, Group.ENERGY, Group.RECOVERY}) {
            assertEquals("VEÍCULO NÃO PRONTO", group.railMetric(false, true));
            if (group != Group.RECOVERY) assertEquals("", group.railMetric(true, true));
        }
    }

    @Test public void drivingReadingsKeepNumericEquivalenceAcrossConsecutivePaints() {
        for (Group group : Group.values()) {
            for (int i = 0; i < group.values.length; i++) {
                String token = group.values[i];
                assertEquals(i, group.index(token));
                assertEquals(i, group.index(" " + token + ".0 "));
                assertEquals(i, group.index(token + ",0"));
                assertEquals(-1, group.index(token + ".1"));
                assertEquals(-1, group.index(""));
            }
            for (String raw : new String[]{null, " ", "?", "NaN", "Infinity", "2147483648"}) {
                assertEquals(-1, group.index(raw));
            }
        }
        for (String raw : new String[]{"TRUE", "1", "1.0", "1,0"}) {
            assertEquals("1", NativePanelDrivingData.toggleState(raw));
        }
        for (String raw : new String[]{"false", "0", "-0.0", "0,0"}) {
            assertEquals("0", NativePanelDrivingData.toggleState(raw));
        }
        assertEquals("", NativePanelDrivingData.toggleState("0.1"));
        assertEquals("", NativePanelDrivingData.toggleState(null));
    }

    @Test public void firstDemoTapUsesOnlyTheEnergyExampleAsASelection() {
        assertEquals("", new NativePanelDrivingData.PedalChange(true, Group.RECOVERY.demoCycleFallback(), "").remember);
        assertEquals("0", NativePanelDrivingData.next(Group.DRIVE, Group.DRIVE.demoCycleFallback()));
        assertEquals("2", NativePanelDrivingData.next(Group.RECOVERY, Group.RECOVERY.demoCycleFallback()));
        assertEquals("1", NativePanelDrivingData.next(Group.ENERGY, Group.ENERGY.demoCycleFallback()));
        assertEquals("0", NativePanelDrivingData.next(Group.ENERGY, ""));
        assertEquals("1", NativePanelDrivingData.next(Group.RECOVERY, "0"));
    }

    @Test public void toggleEchoUsesTheSameBooleanAsTheVisibleState() {
        assertTrue(NativePanelDrivingData.isToggle(NativePanelDrivingData.ESP_KEY));
        assertTrue(NativePanelDrivingData.isToggle(NativePanelDrivingData.PEDAL_KEY));
        for (Group group : new Group[]{Group.DRIVE, Group.ENERGY, Group.STEERING, Group.RECOVERY}) {
            assertFalse(NativePanelDrivingData.isToggle(group.key));
        }
        for (String on : Arrays.asList("1", "1.0", "true", "True")) {
            assertTrue(on, NativePanelDrivingData.toggleConfirmed("1", on));
            assertFalse(on, NativePanelDrivingData.toggleConfirmed("0", on));
        }
        for (String off : Arrays.asList("0", "0.0", "false", "False")) {
            assertTrue(off, NativePanelDrivingData.toggleConfirmed("0", off));
            assertFalse(off, NativePanelDrivingData.toggleConfirmed("1", off));
        }
        assertFalse(NativePanelDrivingData.toggleConfirmed("0", "unknown"));
    }

    @Test public void canReverseAToggleBeforeConfirmationArrives() {
        String enable = NativePanelDrivingData.nextToggle("0");
        assertEquals("1", enable);
        assertEquals("0", NativePanelDrivingData.nextToggle(enable));
        assertEquals("1", NativePanelDrivingData.nextToggle(""));
        assertEquals("0", NativePanelDrivingData.nextToggle("true"));
    }

    @Test public void drivingChipPressUsesTheStrongFillFromItsOwnTheme() {
        assertEquals(0xe00c1219, NativePanelDrivingData.strongFill(false, true));
        assertEquals(0xebf7fafc, NativePanelDrivingData.strongFill(false, false));
        assertEquals(0xf00e141b, NativePanelDrivingData.strongFill(true, true));
        assertEquals(0xf7f7fafc, NativePanelDrivingData.strongFill(true, false));
    }

    @Test public void preservesRoadOnlyCycleAndReturnsFromTerrainAtNormal() {
        assertEquals("0", NativePanelDrivingData.next(Group.DRIVE, "2"));
        assertEquals("1", NativePanelDrivingData.next(Group.DRIVE, "0"));
        assertEquals("2", NativePanelDrivingData.next(Group.DRIVE, "1"));
        for (String offRoad : new String[]{"3", "4", "5", "11", ""}) {
            assertEquals("0", NativePanelDrivingData.next(Group.DRIVE, offRoad));
        }
        assertEquals("1", NativePanelDrivingData.next(Group.ENERGY, "0"));
        assertEquals("3", NativePanelDrivingData.next(Group.ENERGY, "1"));
        assertEquals("0", NativePanelDrivingData.next(Group.ENERGY, "3"));
        assertEquals("2", NativePanelDrivingData.next(Group.RECOVERY, ""));
        assertEquals("0", NativePanelDrivingData.next(Group.RECOVERY, "2"));
        assertEquals("1", NativePanelDrivingData.next(Group.RECOVERY, "0"));
        assertEquals("2", NativePanelDrivingData.next(Group.RECOVERY, "1"));
    }

    @Test public void placesEveryGroupAndPreservesTheCompactControlSurface() {
        assertArrayEquals(new Group[]{Group.DRIVE}, NativePanelDrivingData.layout(false, 1, 1)[0]);
        assertArrayEquals(new Group[]{Group.ENERGY}, NativePanelDrivingData.layout(false, 1, 1)[1]);
        assertArrayEquals(new Group[]{Group.RECOVERY}, NativePanelDrivingData.layout(false, 1, 1)[2]);
        assertEquals(3, NativePanelDrivingData.optionCount(Group.DRIVE, false, 1, 1));
        assertEquals(7, NativePanelDrivingData.optionCount(Group.DRIVE, false, 2, 1));
        assertEquals(7, NativePanelDrivingData.optionColumns(Group.DRIVE, false, 2, 1));
        assertArrayEquals(new Group[]{Group.ENERGY, Group.RECOVERY}, NativePanelDrivingData.layout(false, 2, 1)[1]);
        assertArrayEquals(new Group[]{Group.DRIVE, Group.ASSIST}, NativePanelDrivingData.layout(false, 3, 1)[0]);
        assertArrayEquals(new Group[]{Group.ENERGY, Group.RECOVERY, Group.STEERING},
                NativePanelDrivingData.layout(false, 3, 1)[1]);
        for (int width : new int[]{1, 2, 3}) {
            Group[][] tall = NativePanelDrivingData.layout(false, width, 2);
            assertEquals(5, tall.length);
            assertArrayEquals(new Group[]{Group.ASSIST}, tall[4]);
            assertEquals(3, NativePanelDrivingData.optionColumns(Group.DRIVE, false, width, 2));
        }
        assertArrayEquals(new Group[]{Group.STEERING, Group.ASSIST}, NativePanelDrivingData.layout(true, 3, 2)[2]);
        assertEquals(4, NativePanelDrivingData.optionColumns(Group.DRIVE, true, 3, 2));
        assertEquals(2, NativePanelDrivingData.optionCount(Group.ASSIST, true, 3, 2));
    }

    @Test public void publishesTheOriginalGlyphsAndOnlyRoadDotsOnTheRail() {
        Set<String> drive = new HashSet<>();
        for (String current : Arrays.copyOf(Group.DRIVE.values, 6)) {
            NativePanelDrivingData.Rail card = new NativePanelDrivingData.Rail(Group.DRIVE, current, false);
            assertTrue(card.glyph.startsWith("M "));
            assertTrue(drive.add(card.glyph));
        }
        NativePanelDrivingData.Rail awd = new NativePanelDrivingData.Rail(Group.DRIVE, "11", false);
        assertEquals("4×4", awd.code);
        assertEquals("", awd.glyph);
        assertEquals(0, awd.progress);
        assertEquals(33, new NativePanelDrivingData.Rail(Group.DRIVE, "2", false).progress);
        assertEquals(67, new NativePanelDrivingData.Rail(Group.DRIVE, "0", false).progress);
        assertEquals(100, new NativePanelDrivingData.Rail(Group.DRIVE, "1", false).progress);
        NativePanelDrivingData.Rail power = new NativePanelDrivingData.Rail(Group.ENERGY, "3", false);
        assertEquals("ev", power.state);
        assertEquals("Totalmente elétrico", power.label);
        NativePanelDrivingData.Rail pedal = new NativePanelDrivingData.Rail(Group.RECOVERY, "2", true);
        assertEquals("onepedal", pedal.state);
        assertEquals("One Pedal", pedal.label);
        assertEquals(100, pedal.progress);
        assertEquals("unknown", new NativePanelDrivingData.Rail(Group.DRIVE, "", false).state);
    }

    @Test public void preservesUnknownStatesAndBadgePrecedence() {
        assertEquals("", Group.RECOVERY.parse("3"));
        assertEquals("0", Group.RECOVERY.parse("0.0"));
        assertEquals("", NativePanelDrivingData.toggleState(""));
        assertEquals("1", NativePanelDrivingData.toggleState("true"));
        assertEquals("DESLIGADO", NativePanelDrivingData.toggleLabel("0", true));
        assertEquals("LIG.", NativePanelDrivingData.toggleLabel("1", false));
        assertEquals("—", NativePanelDrivingData.toggleLabel("", true));
        assertEquals("DEMO · SIMULADO · NÃO É DO VEÍCULO", NativePanelDrivingData.source(true, false, true, 0, 0));
        assertEquals("INDISPONÍVEL · VEÍCULO NÃO PRONTO", NativePanelDrivingData.source(false, false, true, 0, 0));
        assertEquals("PENDENTE · AGUARDANDO O VEÍCULO", NativePanelDrivingData.source(false, true, true, 3, 3));
        assertEquals("VEÍCULO · AO VIVO", NativePanelDrivingData.source(false, true, false, 3, 3));
        assertEquals("PARCIAL · ESTADO DO VEÍCULO", NativePanelDrivingData.source(false, true, false, 2, 3));
        assertEquals("DESATUALIZADO · ESTADO DO VEÍCULO", NativePanelDrivingData.source(false, true, false, 0, 3));
        assertEquals("INDISPONÍVEL · SEM ESTADO DO VEÍCULO", NativePanelDrivingData.source(false, true, false, 0, 0));
    }

    @Test public void turningOffOnePedalRestoresOnlyThePreviouslySelectedLevel() {
        NativePanelDrivingData.PedalChange on = new NativePanelDrivingData.PedalChange(true, "2", "");
        assertEquals("1", on.value);
        assertEquals("2", on.remember);
        assertEquals("", on.restore);
        NativePanelDrivingData.PedalChange off = new NativePanelDrivingData.PedalChange(false, "1", on.remember);
        assertEquals("0", off.value);
        assertEquals("2", off.restore);
        assertEquals("", off.remember);
        assertEquals("", new NativePanelDrivingData.PedalChange(true, "?", "2").remember);
        assertEquals("", new NativePanelDrivingData.PedalChange(false, "1", "").restore);
    }
}
