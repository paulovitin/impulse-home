package com.havalh6.viewer;

/** Driving controls and selected states shared by the widget, popup and rail. */
final class NativePanelDrivingData {
    static int strongFill(boolean popup, boolean night) {
        if (popup) return night ? 0xf00e141b : 0xf7f7fafc;
        return night ? 0xe00c1219 : 0xebf7fafc;
    }

    static final String DRIVE_KEY = TripSetting.KEY_DRIVE_MODE;
    static final String POWER_KEY = TripSetting.KEY_POWER_MODE;
    static final String REGEN_KEY = "car.ev_setting.energy_recovery_level";
    static final String STEER_KEY = "car.drive_setting.steering_wheel_assist_mode";
    static final String ESP_KEY = "car.drive_setting.esp_enable";
    static final String PEDAL_KEY = "car.ev.setting.pedal_control_enable";

    enum Group {
        DRIVE(DRIVE_KEY, "MODO DE CONDUÇÃO", "CONDUÇÃO",
                new String[]{"2", "0", "1", "3", "4", "5", "11"},
                new String[]{"Eco", "Normal", "Esportivo", "Neve", "Areia", "Lama", "AWD"},
                new String[]{"eco", "normal", "sport", "snow", "sand", "mud", "awd"}),
        ENERGY(POWER_KEY, "MODO DE ENERGIA", "ENERGIA",
                new String[]{"0", "1", "3"}, new String[]{"HEV", "EVP", "EV"},
                new String[]{"hev", "evp", "ev"}),
        RECOVERY(REGEN_KEY, "RECUPERAÇÃO DE ENERGIA", "RECUPERAÇÃO",
                new String[]{"2", "0", "1"}, new String[]{"Baixo", "Normal", "Alto"},
                new String[]{"level1", "level2", "level3"}),
        STEERING(STEER_KEY, "ASSISTÊNCIA DA DIREÇÃO", "DIREÇÃO",
                new String[]{"2", "0", "1"}, new String[]{"Conforto", "Normal", "Esportivo"}, null),
        ASSIST("", "ASSISTÊNCIAS", "ASSISTÊNCIAS", new String[0], new String[0], null);

        final String key, heading, shortHeading;
        final String[] values, labels, railStates;

        Group(String key, String heading, String shortHeading, String[] values, String[] labels, String[] railStates) {
            this.key = key;
            this.heading = heading;
            this.shortHeading = shortHeading;
            this.values = values;
            this.labels = labels;
            this.railStates = railStates;
        }

        String railHint(boolean pending, boolean pedalPending) {
            if (pending || this == RECOVERY && pedalPending) {
                switch (this) {
                    case DRIVE: return "Alterando o modo de condução...";
                    case ENERGY: return "Alterando o modo de energia...";
                    case RECOVERY: return "Alterando o modo de recuperação...";
                }
            }
            return "Clique no ícone para alternar e no texto para abrir o painel";
        }

        String railMetric(boolean enabled, boolean onePedal) {
            if (!enabled) return "VEÍCULO NÃO PRONTO";
            if (this != RECOVERY) return "";
            return onePedal ? "TOQUE NO ÍCONE PARA VOLTAR AO NÍVEL" : "SEGURE PARA ONE PEDAL";
        }

        // The preview shows Normal before any choice. Only the energy shortcut
        // uses the displayed default as a starting value in the original viewer.
        String demoCycleFallback() {
            return this == ENERGY ? "0" : "";
        }

        int index(String raw) {
            // Most frames already carry the exact integer token. Only parse alternate forms once.
            if (raw == null || raw.isEmpty()) return -1;
            for (int i = 0; i < values.length; i++) if (values[i].equals(raw)) return i;
            double number = NativePanelData.number(raw);
            if (number != (int) number) return -1;
            for (int i = 0; i < values.length; i++) {
                if (Integer.parseInt(values[i]) == number) return i;
            }
            return -1;
        }

        String parse(String raw) {
            int i = index(raw);
            return i < 0 ? "" : values[i];
        }
    }

    private static final String[] ROAD = {"2", "0", "1"};
    private static final String[] ENERGY_NAMES = {"Híbrido", "Elétrico prioritário", "Totalmente elétrico"};

    private static final Group[][] COMPACT = {{Group.DRIVE}, {Group.ENERGY}, {Group.RECOVERY}};
    private static final Group[][] TWO_WIDE = {{Group.DRIVE}, {Group.ENERGY, Group.RECOVERY}};
    private static final Group[][] THREE_WIDE = {{Group.DRIVE, Group.ASSIST}, {Group.ENERGY, Group.RECOVERY, Group.STEERING}};
    private static final Group[][] TALL = {{Group.DRIVE}, {Group.ENERGY}, {Group.RECOVERY}, {Group.STEERING}, {Group.ASSIST}};
    private static final Group[][] POPUP = {{Group.DRIVE}, {Group.ENERGY, Group.RECOVERY}, {Group.STEERING, Group.ASSIST}};

    private NativePanelDrivingData() {}

    static Group[][] layout(boolean popup, int columns, int rows) {
        if (popup) return POPUP;
        if (rows == 1) {
            if (columns == 1) return COMPACT;
            if (columns == 2) return TWO_WIDE;
            return THREE_WIDE;
        }
        return TALL;
    }

    static int optionCount(Group group, boolean popup, int columns, int rows) {
        if (group == Group.ASSIST) return 2;
        if (group == Group.DRIVE && !popup && columns == 1 && rows == 1) return ROAD.length;
        return group.values.length;
    }

    static int optionColumns(Group group, boolean popup, int columns, int rows) {
        if (group != Group.DRIVE) return optionCount(group, popup, columns, rows);
        if (popup) return 4;
        if (rows == 1 && columns > 1) return group.values.length;
        return 3;
    }

    static Group railGroup(String rail) {
        return "powerMode".equals(rail) ? Group.ENERGY : "regen".equals(rail) ? Group.RECOVERY : Group.DRIVE;
    }

    static boolean modeChanged(String key, String previous, String incoming) {
        Group group;
        switch (key) {
            case DRIVE_KEY: group = Group.DRIVE; break;
            case POWER_KEY: group = Group.ENERGY; break;
            case REGEN_KEY: group = Group.RECOVERY; break;
            case STEER_KEY: group = Group.STEERING; break;
            default: return false;
        }
        int before = group.index(previous), after = group.index(incoming);
        return before >= 0 && after >= 0 && before != after;
    }

    static String next(Group group, String selected) {
        if (group == Group.DRIVE) {
            int at = roadIndex(selected);
            return at < 0 ? "0" : ROAD[(at + 1) % ROAD.length];
        }
        int at = group.index(selected);
        return group.values[(at + 1) % group.values.length];
    }

    // Vehicle boolean parsing is case-sensitive. A braced READY signal uses its first field.
    static boolean ready(String raw) {
        if (raw == null) return false;
        String token = raw.trim();
        if (token.startsWith("{")) {
            int end = token.indexOf(',');
            if (end < 0) end = token.endsWith("}") ? token.length() - 1 : token.length();
            token = token.substring(1, end).trim();
        }
        return "1".equals(token) || "true".equals(token);
    }

    static String toggleState(String raw) {
        if ("1".equals(raw) || "true".equalsIgnoreCase(raw)) return "1";
        if ("0".equals(raw) || "false".equalsIgnoreCase(raw)) return "0";
        double number = NativePanelData.number(raw);
        return number == 1 ? "1" : number == 0 ? "0" : "";
    }

    static boolean isToggle(String key) {
        return ESP_KEY.equals(key) || PEDAL_KEY.equals(key);
    }

    static boolean toggleConfirmed(String requested, String raw) {
        return requested.equals(toggleState(raw));
    }

    static String nextToggle(String requestedOrConfirmed) {
        return "1".equals(toggleState(requestedOrConfirmed)) ? "0" : "1";
    }

    static String toggleLabel(String value, boolean popup) {
        if (value.isEmpty()) return NativePanelData.DASH;
        if (popup) return "1".equals(value) ? "LIGADO" : "DESLIGADO";
        return "1".equals(value) ? "LIG." : "DESL.";
    }

    static String source(boolean demo, boolean ready, boolean pending, int fresh, int known) {
        if (demo) return "DEMO · SIMULADO · NÃO É DO VEÍCULO";
        if (!ready) return "INDISPONÍVEL · VEÍCULO NÃO PRONTO";
        if (pending) return "PENDENTE · AGUARDANDO O VEÍCULO";
        if (fresh == 3) return "VEÍCULO · AO VIVO";
        if (fresh > 0) return "PARCIAL · ESTADO DO VEÍCULO";
        if (known > 0) return "DESATUALIZADO · ESTADO DO VEÍCULO";
        return "INDISPONÍVEL · SEM ESTADO DO VEÍCULO";
    }

    static final class PedalChange {
        final String value, remember, restore;

        PedalChange(boolean on, String selectedRecovery, String previousRecovery) {
            value = on ? "1" : "0";
            remember = on ? Group.RECOVERY.parse(selectedRecovery) : "";
            restore = on ? "" : Group.RECOVERY.parse(previousRecovery);
        }
    }

    static final class Rail {
        final String label, state, glyph, code;
        final int progress;

        Rail(Group group, String selected, boolean onePedal) {
            int at = group.index(selected);
            boolean pedal = group == Group.RECOVERY && onePedal;
            if (pedal) label = "One Pedal";
            else if (at < 0) label = NativePanelData.DASH;
            else label = group == Group.ENERGY ? ENERGY_NAMES[at] : group.labels[at];
            state = pedal ? "onepedal" : at < 0 ? "unknown" : group.railStates[at];
            progress = pedal ? 100 : Math.round((1 + (group == Group.DRIVE ? roadIndex(selected) : at)) * 100 / 3f);
            glyph = group == Group.DRIVE ? NativePanelDrivingGlyphs.forOption(group, selected) : "";
            code = group == Group.DRIVE && "11".equals(selected) ? "4×4" : "";
        }
    }

    private static int roadIndex(String selected) {
        for (int i = 0; i < ROAD.length; i++) if (ROAD[i].equals(selected)) return i;
        return -1;
    }
}
