package com.freesia.system.audit.internal.management.query;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Frozen aliases for old rows. Never infer a specific failure from a shared business code. */
final class LogCodes {
    private LogCodes() {}

    private static final Map<String, String> LEGACY = Map.ofEntries(
            Map.entry("400", "BAD_REQUEST"),
            Map.entry("401", "UNAUTHORIZED"),
            Map.entry("403", "FORBIDDEN"),
            Map.entry("404", "NOT_FOUND"),
            Map.entry("405", "METHOD_NOT_ALLOWED"),
            Map.entry("406", "NOT_ACCEPTABLE"),
            Map.entry("408", "REQUEST_TIMEOUT"),
            Map.entry("409", "CONFLICT"),
            Map.entry("413", "PAYLOAD_TOO_LARGE"),
            Map.entry("415", "UNSUPPORTED_MEDIA_TYPE"),
            Map.entry("429", "TOO_MANY_REQUESTS"),
            Map.entry("500", "INTERNAL_ERROR"),
            Map.entry("501", "NOT_IMPLEMENTED"),
            Map.entry("502", "BAD_GATEWAY"),
            Map.entry("503", "SERVICE_UNAVAILABLE"),
            Map.entry("504", "GATEWAY_TIMEOUT"),
            Map.entry("10001", "INVALID_CREDENTIALS"),
            Map.entry("10002", "ACCESS_EXPIRED"),
            Map.entry("10003", "SESSION_INVALID"),
            Map.entry("10004", "PASSWORD_PAUSED"),
            Map.entry("10005", "PASSWORD_CAPACITY"),
            Map.entry("10006", "BOOTSTRAP_COMPLETED"),
            Map.entry("10008", "ORGANIZATION_REFERENCED"),
            Map.entry("10009", "ORGANIZATION_CYCLE"),
            Map.entry("10010", "EXCLUSIVE_OWNER"),
            Map.entry("10013", "MENU_HAS_CHILDREN"),
            Map.entry("10014", "MENU_PARENT_INVALID"),
            Map.entry("10017", "ROLE_DELETION_CHANGED"),
            Map.entry("10018", "ACCOUNT_MUST_BE_DISABLED"),
            Map.entry("10019", "ACCOUNT_DELETION_CHANGED"),
            Map.entry("10020", "SUPER_ACCOUNT_PROTECTED"),
            Map.entry("10021", "VERIFICATION_PAUSED"),
            Map.entry("10101", "PROOF_INVALID"),
            Map.entry("10102", "VERIFICATION_FAILED"),
            Map.entry("10103", "FACTOR_UNAVAILABLE"),
            Map.entry("10104", "STATE_CHANGED"),
            Map.entry("10105", "SECRET_UNAVAILABLE"),
            Map.entry("10106", "CODE_REPLAYED"),
            Map.entry("10107", "EMAIL_USED"),
            Map.entry("10108", "CODE_TOO_SOON"),
            Map.entry("10109", "CODE_EXHAUSTED"),
            Map.entry("10110", "MAIL_UNCONFIRMED"),
            Map.entry("10111", "MAIL_REJECTED"),
            Map.entry("10116", "LOGIN_DISABLED"),
            Map.entry("10112", "RECOVERY_DISABLED"),
            Map.entry("10113", "RECOVERY_UNCERTAIN"),
            Map.entry("10114", "PASSWORD_UNCHANGED"),
            Map.entry("10115", "RECOVERY_MAIL_UNAVAILABLE"),
            Map.entry("13003", "FILE_REFERENCED"),
            Map.entry("13008", "FILE_UNCERTAIN"),
            Map.entry("13009", "FILE_BUSY"),
            Map.entry("13010", "FILE_WRITE_CLEANUP"),
            Map.entry("13011", "FILE_READ_CLEANUP"),
            Map.entry("13016", "FILE_EXPIRED"),
            Map.entry("13017", "FILE_INCOMPLETE"),
            Map.entry("12001", "MAIL_INVALID_INPUT"),
            Map.entry("12003", "MAIL_GROUP_REFERENCED"),
            Map.entry("12004", "MAIL_SECRET_UNAVAILABLE"),
            Map.entry("12005", "MAIL_NO_ACCOUNT"),
            Map.entry("12006", "MAIL_TEMPLATE_INVALID"),
            Map.entry("12007", "MAIL_TEMPLATE_READ_ONLY"),
            Map.entry("12008", "MAIL_TEMPLATE_IMMUTABLE"),
            Map.entry("12009", "MAIL_QUEUE_FULL"),
            Map.entry("12012", "MAIL_TEMPLATE_CONTENT_UNSAFE"),
            Map.entry("12013", "MAIL_ENDPOINT_CREDENTIAL_REQUIRED"),
            Map.entry("14001", "ARCHIVE_POLICY"),
            Map.entry("14002", "ARCHIVE_DESTINATION"),
            Map.entry("14003", "ARCHIVE_BUSY"),
            Map.entry("14004", "ARCHIVE_EMPTY"),
            Map.entry("14005", "ARCHIVE_INTEGRITY"),
            Map.entry("14006", "ARCHIVE_PERIOD"));
    private static final Map<String, String> NUMBERS = LEGACY.entrySet().stream()
            .collect(Collectors.toUnmodifiableMap(Map.Entry::getValue, Map.Entry::getKey));

    static String outcome(String value) {
        return LEGACY.getOrDefault(value, value);
    }

    static List<String> aliases(String value) {
        String reason = outcome(value);
        String number = NUMBERS.get(reason);
        return number == null ? List.of(reason) : List.of(reason, number);
    }
}
