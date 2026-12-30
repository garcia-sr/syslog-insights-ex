package org.opennms.plugins.sysloginsightsex.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The generic UEIs Syslogd assigns when no syslogd-configuration rule matched:
 * {@code uei.opennms.org/syslogd/<facility>/<Severity>}.
 *
 * <p>Facility names come from Syslogd's SyslogFacility enum ({@code system}, {@code lpd}) and from the
 * shipped Syslogd.events.xml ({@code daemon}, {@code lpr}); both spellings are matched.</p>
 */
public final class SyslogUeis {
    public static final String PREFIX = "uei.opennms.org/syslogd/";

    public static final List<String> FACILITIES = List.of(
            "kernel", "user", "mail", "system", "daemon", "auth", "syslog", "lpd", "lpr", "news", "uucp",
            "clock", "authpriv", "ftp", "ntp", "audit", "alert", "cron",
            "local0", "local1", "local2", "local3", "local4", "local5", "local6", "local7", "unknown");

    /** Ordered most to least severe; the UI and exports sort by this order. */
    public static final List<String> SEVERITIES = List.of(
            "Emergency", "Alert", "Critical", "Error", "Warning", "Notice", "Informational", "Debug", "All", "Unknown");

    private static final List<String> GENERIC;

    static {
        final List<String> ueis = new ArrayList<>(FACILITIES.size() * SEVERITIES.size());
        for (String facility : FACILITIES) {
            for (String severity : SEVERITIES) {
                ueis.add(PREFIX + facility + "/" + severity);
            }
        }
        GENERIC = Collections.unmodifiableList(ueis);
    }

    private SyslogUeis() {
    }

    public static List<String> generic() {
        return GENERIC;
    }

    /** Facility part of a generic syslogd UEI, or null for any other UEI. */
    public static String facilityOf(String uei) {
        final String[] parts = split(uei);
        return parts == null ? null : parts[0];
    }

    /** Severity part of a generic syslogd UEI, or null for any other UEI. */
    public static String severityOf(String uei) {
        final String[] parts = split(uei);
        return parts == null ? null : parts[1];
    }

    public static int severityRank(String severity) {
        final int idx = SEVERITIES.indexOf(severity);
        return idx < 0 ? SEVERITIES.size() : idx;
    }

    private static String[] split(String uei) {
        if (uei == null || !uei.startsWith(PREFIX)) {
            return null;
        }
        final String[] parts = uei.substring(PREFIX.length()).split("/");
        return parts.length == 2 ? parts : null;
    }
}
