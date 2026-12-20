package cn.qingxiu.service;

/** Account credential changes. Email verification is deliberately not enabled yet. */
public final class AccountSecurityService {
    public static final class SecurityException extends Exception {
        private final int status;
        private final String code;
        public SecurityException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
        public int status() { return status; }
        public String code() { return code; }
    }

    private AccountSecurityService() { }

    public static void changePassword(long userId, String currentPassword, String newPassword) throws SecurityException {
        try {
            AuthService.changePassword(userId, currentPassword, newPassword);
            RememberService.revokeAll(userId);
        } catch (AuthService.AuthException error) {
            throw new SecurityException(error.status(), error.code(), error.getMessage());
        }
    }
}
