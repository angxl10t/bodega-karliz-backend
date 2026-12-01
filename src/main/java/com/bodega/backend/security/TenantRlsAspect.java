package com.bodega.backend.security;

import com.bodega.backend.service.TenantService;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Aspecto AOP de Defensa en Profundidad:
 * Propaga el contexto de inquilino (Tenant) a la sesión de PostgreSQL dentro de cada
 * transacción activa mediante 'set_config(..., true)'.
 *
 * Al usar el flag 'is_local = true', PostgreSQL garantiza que la variable de sesión
 * se restablece automáticamente al finalizar la transacción (COMMIT / ROLLBACK),
 * protegiendo la integridad del pool de conexiones HikariCP.
 */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 50)
public class TenantRlsAspect {

    private static final Logger log = LoggerFactory.getLogger(TenantRlsAspect.class);
    private static final ThreadLocal<Boolean> IN_RLS_SET = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private final JdbcTemplate jdbcTemplate;
    private final TenantService tenantService;

    public TenantRlsAspect(JdbcTemplate jdbcTemplate, TenantService tenantService) {
        this.jdbcTemplate = jdbcTemplate;
        this.tenantService = tenantService;
    }

    @Before("(@annotation(org.springframework.transaction.annotation.Transactional) || within(@org.springframework.transaction.annotation.Transactional *)) " +
            "&& execution(* com.bodega.backend.service..*(..)) " +
            "&& !within(com.bodega.backend.service.TenantService)")
    public void setTenantSession() {
        if (Boolean.TRUE.equals(IN_RLS_SET.get()) || !TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }
        IN_RLS_SET.set(Boolean.TRUE);
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
                return;
            }

            boolean isSuperAdmin = auth.getAuthorities().stream()
                    .anyMatch(a -> a.getAuthority().equals("ROLE_SUPERADMIN"));

            if (isSuperAdmin) {
                jdbcTemplate.queryForObject("SELECT set_config('app.current_tenant_id', ?, true)", String.class, "SUPERADMIN");
            } else {
                Long idBodega = tenantService.getCurrentBodegaId();
                if (idBodega != null && idBodega > 0) {
                    jdbcTemplate.queryForObject("SELECT set_config('app.current_tenant_id', ?, true)", String.class, String.valueOf(idBodega));
                }
            }
        } catch (AccessDeniedException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("[TenantRlsAspect] No se pudo aplicar set_config RLS en la transacción actual: {}", ex.getMessage());
        } finally {
            IN_RLS_SET.remove();
        }
    }
}
