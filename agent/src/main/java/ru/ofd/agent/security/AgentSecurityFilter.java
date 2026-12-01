package ru.ofd.agent.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.ofd.marking.contract.AgentApi;

/**
 * 1) IP клиента (request.getRemoteAddr(), заголовки X-Forwarded-* НЕ учитываются) должен быть в белом списке — иначе 403;
 * 2) для всех путей кроме /health нужен заголовок X-Agent-Token с верным токеном — иначе 401.
 */
public class AgentSecurityFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(AgentSecurityFilter.class);

    private final AllowlistHolder allowlist;
    private final byte[] token;

    public AgentSecurityFilter(AllowlistHolder allowlist, String token) {
        this.allowlist = allowlist;
        this.token = token.getBytes(StandardCharsets.UTF_8);
    }


    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String ip = request.getRemoteAddr();
        if (request.getRequestURI().startsWith(LOCAL_PREFIX)) {
            // Локальное API для значка в трее и окна настроек: только с этой же машины, без токена, без секретов.
            if (isLoopback(ip)) {
                chain.doFilter(request, response);
            } else {
                log.warn("Отклонён запрос {} с IP {}: локальное API доступно только с 127.0.0.1", request.getRequestURI(), ip);
                deny(response, HttpServletResponse.SC_FORBIDDEN, "Local API is loopback-only");
            }
            return;
        }
        if (!allowlist.get().allows(ip)) {
            log.warn("Отклонён запрос {} {} с IP {}: адреса нет в белом списке agent.allowed-ips",
                    request.getMethod(), request.getRequestURI(), ip);
            deny(response, HttpServletResponse.SC_FORBIDDEN, "IP " + ip + " is not allowed");
            return;
        }
        if (!AgentApi.HEALTH.equals(request.getRequestURI())) {
            String provided = request.getHeader(AgentApi.TOKEN_HEADER);
            if (provided == null || !MessageDigest.isEqual(token, provided.getBytes(StandardCharsets.UTF_8))) {
                log.warn("Отклонён запрос {} {} с IP {}: неверный или отсутствующий {}",
                        request.getMethod(), request.getRequestURI(), ip, AgentApi.TOKEN_HEADER);
                deny(response, HttpServletResponse.SC_UNAUTHORIZED, "Invalid agent token");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    public static final String LOCAL_PREFIX = "/local/";

    static boolean isLoopback(String ip) {
        if (ip == null) return false;
        return ip.startsWith("127.") || ip.equals("::1") || ip.equals("0:0:0:0:0:0:0:1");
    }

    private static void deny(HttpServletResponse response, int code, String msg) throws IOException {
        response.setStatus(code);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + msg.replace("\"", "'") + "\"}");
    }
}
