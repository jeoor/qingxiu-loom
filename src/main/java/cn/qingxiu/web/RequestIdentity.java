package cn.qingxiu.web;

import cn.qingxiu.service.ClientIpPolicy;
import cn.qingxiu.service.GuestIdentityService;
import jakarta.servlet.http.HttpServletRequest;

/** Web-layer adapter that turns servlet headers into trusted identity values for services. */
public final class RequestIdentity {
    private RequestIdentity() { }

    public static String clientIp(HttpServletRequest request) {
        return ClientIpPolicy.resolve(
            request.getRemoteAddr(),
            request.getHeader("X-Real-IP"),
            request.getHeader("X-Forwarded-For"));
    }

    public static String guestDeviceHash(HttpServletRequest request) {
        return GuestIdentityService.deviceHash(clientIp(request), request.getHeader("User-Agent"));
    }
}
