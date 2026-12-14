package com.havalh6.viewer;

/** The flattened Tabler paths from the original driving card, on a 24×24 grid. */
final class NativePanelDrivingGlyphs {
    // Tabler Icons © 2020–2024 Paweł Kuna, MIT. https://github.com/tabler/tabler-icons
    private NativePanelDrivingGlyphs() {}

    static String forOption(NativePanelDrivingData.Group group, String value) {
        switch (group) {
            case DRIVE:
                switch (value) {
                    case "0": // road
                        return "M 4 19 L 8 5 M 16 5 L 20 19 M 12 8 L 12 6 M 12 13 L 12 11 M 12 18 L 12 16";
                    case "1": // bolt
                        return "M 13 3 L 13 10 L 19 10 L 11 21 L 11 14 L 5 14 L 13 3";
                    case "2": // leaf
                        return "M 5 21 C 5.5 16.5 7.5 13 12 11 M 9 18 C 15.22 18 19.5 14.71 20 6 L 20 4 L 15.99 4 "
                                + "C 6.99 4 4 8 3.99 13 C 3.99 14 3.99 16 5.99 18 L 8.99 18 L 9 18";
                    case "3": // snowflake
                        return "M 10 4 L 12 5 L 14 4 M 12 2 L 12 8.5 L 15 10.22 M 17.93 6.27 L 18.06 8.5 "
                                + "L 19.93 9.73 M 20.66 7 L 15.03 10.25 L 15.04 13.71 M 19.93 14.27 L 18.06 15.5 "
                                + "L 17.93 17.73 M 20.66 17 L 15.03 13.75 L 12.04 15.49 M 14 20 L 12 19 L 10 20 "
                                + "M 12 22 L 12 15.5 L 9 13.78 M 6.07 17.73 L 5.94 15.5 L 4.07 14.27 M 3.34 17 "
                                + "L 8.97 13.75 L 8.96 10.29 M 4.07 9.73 L 5.94 8.5 L 6.07 6.27 M 3.34 7 L 8.97 10.25 "
                                + "L 11.96 8.51";
                    case "4": // ripple
                        return "M 3 7 C 6 5 9 5 12 7 C 15 9 18 9 21 7 M 3 17 C 6 15 9 15 12 17 C 15 19 18 19 21 17 "
                                + "M 3 12 C 6 10 9 10 12 12 C 15 14 18 14 21 12";
                    case "5": // droplets
                        return "M 4.07 20.3 C 5.19 21.24 6.81 21.24 7.93 20.3 C 9.04 19.36 9.32 17.76 8.6 16.5 "
                                + "L 6.5 13.28 C 6.39 13.11 6.2 13 6 13 C 5.8 13 5.61 13.11 5.5 13.28 L 3.4 16.5 "
                                + "C 2.67 17.76 2.96 19.36 4.07 20.3 M 16.07 20.3 "
                                + "C 17.19 21.24 18.81 21.24 19.93 20.3 C 21.04 19.36 21.32 17.76 20.6 16.5 "
                                + "L 18.5 13.28 C 18.39 13.11 18.2 13 18 13 C 17.8 13 17.61 13.11 17.5 13.28 "
                                + "L 15.4 16.5 C 14.67 17.76 14.96 19.36 16.07 20.3 M 10.07 10.3 "
                                + "C 11.19 11.24 12.81 11.24 13.93 10.3 C 15.04 9.36 15.32 7.76 14.6 6.5 L 12.5 3.28 "
                                + "C 12.39 3.11 12.2 3 12 3 C 11.8 3 11.61 3.11 11.5 3.28 L 9.4 6.5 "
                                + "C 8.67 7.76 8.96 9.36 10.07 10.3 L 10.07 10.3";
                    default: return "";
                }
            case RECOVERY:
                switch (value) {
                    case "2": return "M 6 19 L 6 14";
                    case "0": return "M 6 19 L 6 14 M 12 19 L 12 10";
                    case "1": return "M 6 19 L 6 14 M 12 19 L 12 10 M 18 19 L 18 6";
                    default: return "";
                }
            case STEERING:
                return "M 3 12 C 3 16.97 7.03 21 12 21 C 16.97 21 21 16.97 21 12 C 21 7.03 16.97 3 12 3 C 7.03 3 3 7.03 3 12 "
                        + "M 10 12 C 10 13.1 10.9 14 12 14 C 13.1 14 14 13.1 14 12 C 14 10.9 13.1 10 12 10 C 10.9 10 10 10.9 10 12 "
                        + "M 12 14 L 12 21 M 10 12 L 3.25 10 M 14 12 L 20.75 10";
            default: return "";
        }
    }
}
