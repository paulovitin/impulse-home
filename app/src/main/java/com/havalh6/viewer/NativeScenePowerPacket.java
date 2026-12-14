package com.havalh6.viewer;

/** The five authoritative v1 fields from Impulse. Older publishers appended a label. */
final class NativeScenePowerPacket {
    final String state;
    final boolean ice;
    final int front;
    final int rear;

    private NativeScenePowerPacket(String state, boolean ice, int front, int rear) {
        this.state = state;
        this.ice = ice;
        this.front = front;
        this.rear = rear;
    }

    static NativeScenePowerPacket parse(String raw) {
        if (raw == null) return null;
        String[] fields = raw.split("\\|", 6);
        if (fields.length < 5 || !fields[0].equals("v1")) return null;
        switch (fields[1]) {
            case "idle": case "ev": case "hybrid": case "ice": case "regen": case "charge": break;
            default: return null;
        }
        if (!(fields[2].equals("0") || fields[2].equals("1"))) return null;
        if (!signedDecimal(fields[3]) || !signedDecimal(fields[4])) return null;
        try {
            return new NativeScenePowerPacket(fields[1], fields[2].equals("1"),
                    Long.compare(Long.parseLong(fields[3]), 0), Long.compare(Long.parseLong(fields[4]), 0));
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    private static boolean signedDecimal(String value) {
        int start = value.startsWith("-") ? 1 : 0;
        if (value.length() <= start) return false;
        for (int i = start; i < value.length(); i++) {
            char digit = value.charAt(i);
            if (digit < '0' || digit > '9') return false;
        }
        return true;
    }
}
