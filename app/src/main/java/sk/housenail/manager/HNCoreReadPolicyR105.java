package sk.housenail.manager;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Read-only compatibility with the server's bounded Smart Sync protocol. */
final class HNCoreReadPolicyR105 {
    private HNCoreReadPolicyR105() {}

    static boolean supportsAction(String action) {
        return "adminList".equals(action) || "adminLoyaltyList".equals(action) ||
            "adminBookingConfig".equals(action);
    }

    static boolean calendarSupportsDelta(String from, String to) {
        try {
            LocalDate start = LocalDate.parse(from), end = LocalDate.parse(to);
            long days = ChronoUnit.DAYS.between(start, end);
            return days >= 0 && days <= 31;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean optionalProtocolRejected(String action, int status, String code, String message) {
        if (status != 400 || !supportsAction(action)) return false;
        return "SMART_SYNC_INVALID".equals(code) || "UNKNOWN_ACTION".equals(code) ||
            ((code == null || code.isEmpty()) &&
                ("Unknown action".equals(message) || "SMART_SYNC_INVALID".equals(message) ||
                 "Yêu cầu không thể thực hiện. Vui lòng kiểm tra thông tin và thử lại.".equals(message)));
    }

    static boolean sameReadScope(long started, long current, long diskStarted, long diskCurrent,
                                 boolean currentSession) {
        return currentSession && started == current && diskStarted == diskCurrent;
    }

    static String backendBuild(String release, String build) {
        return build != null && build.length() <= 80 && build.matches("[A-Za-z0-9._-]+")
            ? build : release;
    }
}
