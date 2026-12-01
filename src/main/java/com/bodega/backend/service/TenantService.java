package com.bodega.backend.service;

import com.bodega.backend.entity.Bodega;
import com.bodega.backend.exception.ResourceNotFoundException;
import com.bodega.backend.repository.BodegaRepository;
import com.bodega.backend.security.UserSecurityCacheService;
import com.bodega.backend.security.UserSecurityProfile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Servicio centralizado para la resolución segura del inquilino (Tenant/Bodega)
 * en el contexto de ejecución actual. Opera fail-closed ante sesiones anónimas o sin tienda.
 */
@Service
public class TenantService {

    private final UserSecurityCacheService userSecurityCacheService;
    private final BodegaRepository bodegaRepository;

    public TenantService(UserSecurityCacheService userSecurityCacheService,
                         BodegaRepository bodegaRepository) {
        this.userSecurityCacheService = userSecurityCacheService;
        this.bodegaRepository = bodegaRepository;
    }

    /**
     * Obtiene el ID de la bodega del usuario autenticado en la sesión.
     * Falla cerrado con AccessDeniedException si no existe sesión autenticada
     * o si un usuario no-SUPERADMIN carece de bodega asignada.
     */
    public Long getCurrentBodegaId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
            throw new AccessDeniedException("Sesión no autenticada para operar sobre una tienda.");
        }

        Optional<UserSecurityProfile> profile = userSecurityCacheService.getSecurityProfile(auth.getName());
        if (profile.isEmpty()) {
            throw new AccessDeniedException("No se pudo verificar el perfil de seguridad del usuario en sesión.");
        }

        if (profile.get().getIdBodega() != null) {
            return profile.get().getIdBodega();
        }

        if ("SUPERADMIN".equalsIgnoreCase(profile.get().getRol())) {
            return bodegaRepository.findFirstByOrderByIdBodegaAsc()
                    .map(Bodega::getIdBodega)
                    .orElseThrow(() -> new ResourceNotFoundException("No existe ninguna bodega configurada en el sistema."));
        }

        throw new AccessDeniedException("El usuario autenticado no tiene una bodega asignada.");
    }

    /**
     * Obtiene la entidad Bodega correspondiente al inquilino autenticado.
     */
    public Bodega getCurrentBodega() {
        Long idBodega = getCurrentBodegaId();
        return bodegaRepository.findById(idBodega)
                .orElseThrow(() -> new ResourceNotFoundException("Bodega no configurada en el sistema (ID: " + idBodega + ")."));
    }
}
