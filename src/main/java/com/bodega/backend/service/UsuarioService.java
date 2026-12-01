package com.bodega.backend.service;

import com.bodega.backend.dto.UsuarioDTO;
import com.bodega.backend.entity.Usuario;
import com.bodega.backend.repository.UsuarioRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class UsuarioService {

    private final UsuarioRepository usuarioRepository;
    private final com.bodega.backend.repository.BodegaRepository bodegaRepository;
    private final com.bodega.backend.repository.RecuperacionClaveRepository recuperacionClaveRepository;
    private final PasswordEncoder passwordEncoder;
    private final com.bodega.backend.security.UserSecurityCacheService userSecurityCacheService;

    public UsuarioService(UsuarioRepository usuarioRepository, 
                          com.bodega.backend.repository.BodegaRepository bodegaRepository,
                          com.bodega.backend.repository.RecuperacionClaveRepository recuperacionClaveRepository,
                          PasswordEncoder passwordEncoder,
                          com.bodega.backend.security.UserSecurityCacheService userSecurityCacheService) {
        this.usuarioRepository = usuarioRepository;
        this.bodegaRepository = bodegaRepository;
        this.recuperacionClaveRepository = recuperacionClaveRepository;
        this.passwordEncoder = passwordEncoder;
        this.userSecurityCacheService = userSecurityCacheService;
    }

    @Transactional(readOnly = true)
    public List<UsuarioDTO> listarTodos() {
        Usuario admin = obtenerUsuarioEnSesion();
        if (admin != null && "SUPERADMIN".equalsIgnoreCase(admin.getRol())) {
            return usuarioRepository.findAllByOrderByRolAscUsernameAsc().stream()
                    .map(this::mapToDTO)
                    .collect(Collectors.toList());
        }
        if (admin != null && admin.getBodega() != null) {
            return usuarioRepository.findByBodega_IdBodegaOrderByRolAscUsernameAsc(admin.getBodega().getIdBodega())
                    .stream()
                    .map(this::mapToDTO)
                    .collect(Collectors.toList());
        }
        // Principio Fail-Closed: Si no es SUPERADMIN ni tiene bodega vinculada, denegar acceso
        throw new org.springframework.security.access.AccessDeniedException(
                "No tienes una tienda o bodega asociada para consultar usuarios."
        );
    }

    @Transactional
    public UsuarioDTO crearUsuario(UsuarioDTO dto) {
        String normalizedUsername = dto.getUsername() != null ? dto.getUsername().trim().toLowerCase() : "";
        if (normalizedUsername.isBlank()) {
            throw new RuntimeException("El nombre de usuario no puede estar vacío.");
        }

        if (!normalizedUsername.matches("^[a-zA-Z0-9._-]+$")) {
            throw new RuntimeException("El nombre de usuario solo puede contener letras, números, puntos (.), guiones (-) y guiones bajos (_), sin espacios ni acentos.");
        }

        if (dto.getPassword() == null || dto.getPassword().trim().length() < 4 || dto.getPassword().trim().length() > 72) {
            throw new RuntimeException("La contraseña inicial o PIN es obligatoria y debe tener entre 4 y 72 caracteres.");
        }

        String normalizedRol = dto.getRol() != null ? dto.getRol().trim().toUpperCase() : "";
        if (!"ADMIN".equals(normalizedRol) && !"CAJERO".equals(normalizedRol)) {
            throw new RuntimeException("El rol asignado debe ser ADMIN o CAJERO.");
        }

        if ("ADMIN".equals(normalizedRol) && dto.getPassword().trim().length() < 8) {
            throw new RuntimeException("La contraseña para un administrador debe tener al menos 8 caracteres.");
        }

        Usuario admin = obtenerUsuarioEnSesion();
        if (admin == null) {
            throw new org.springframework.security.access.AccessDeniedException("Usuario no autenticado para crear usuarios.");
        }
        com.bodega.backend.entity.Bodega bodega = admin.getBodega();
        if (bodega == null) {
            if ("SUPERADMIN".equalsIgnoreCase(admin.getRol()) && dto.getIdBodega() != null && dto.getIdBodega() > 0) {
                bodega = bodegaRepository.findById(dto.getIdBodega()).orElse(null);
            }
            if (bodega == null) {
                throw new org.springframework.security.access.AccessDeniedException("Debes pertenecer a una bodega o indicar una tienda válida como SUPERADMIN.");
            }
        }

        // Feature Gating: En Plan BÁSICO se permiten hasta 2 cajeros activos + 1 admin (total 3 activos)
        if (bodega != null) {
            String plan = (bodega.getPlan() != null) ? bodega.getPlan().toUpperCase() : "PRO";
            if ("BASICO".equals(plan)) {
                long usuariosActivos = usuarioRepository.countByBodega_IdBodegaAndEstadoTrue(bodega.getIdBodega());
                if (usuariosActivos >= 3) {
                    throw new RuntimeException("El 'Plan Bodega' permite hasta 2 cajeros activos. " +
                            "Para habilitar personal y turnos ilimitados, actualiza al 'Plan Minimarket Pro'.");
                }
            }
        }

        // Resolución Inteligente de Duplicados
        java.util.Optional<Usuario> usuarioExistenteOpt = usuarioRepository.findByUsernameIgnoreCase(normalizedUsername);
        if (usuarioExistenteOpt.isPresent()) {
            Usuario usuarioExistente = usuarioExistenteOpt.get();
            boolean esMismaBodega = bodega != null && usuarioExistente.getBodega() != null &&
                    bodega.getIdBodega().equals(usuarioExistente.getBodega().getIdBodega());

            if (esMismaBodega) {
                if (!usuarioExistente.getEstado()) {
                    usuarioExistente.setEstado(true);
                    usuarioExistente.setPassword(passwordEncoder.encode(dto.getPassword().trim()));
                    String pinExistente = "CAJERO".equals(normalizedRol)
                            ? (dto.getPin() != null && !dto.getPin().isBlank()
                                ? dto.getPin().trim()
                                : (dto.getPassword().trim().matches("^[0-9]{4,6}$") ? dto.getPassword().trim() : null))
                            : null;
                    usuarioExistente.setPin(pinExistente != null ? passwordEncoder.encode(pinExistente) : null);
                    usuarioExistente.setRol(normalizedRol);
                    if (dto.getNombreCompleto() != null && !dto.getNombreCompleto().isBlank()) {
                        usuarioExistente.setNombreCompleto(dto.getNombreCompleto().trim());
                    }
                    if (dto.getEmail() != null && !dto.getEmail().isBlank()) {
                        usuarioExistente.setEmail(dto.getEmail().trim().toLowerCase());
                    }
                    usuarioExistente.setFechaCambioClave(OffsetDateTime.now());
                    Usuario reactivado = usuarioRepository.save(usuarioExistente);
                    userSecurityCacheService.evict(reactivado.getUsername());
                    return mapToDTO(reactivado);
                } else {
                    throw new RuntimeException("Ya existe un usuario activo con el nombre '" + normalizedUsername + "' en tu bodega.");
                }
            } else {
                String slugBodega = (bodega != null && bodega.getNombreComercial() != null)
                        ? bodega.getNombreComercial().toLowerCase().replaceAll("[^a-z0-9]", "")
                        : "b" + (bodega != null ? bodega.getIdBodega() : "1");
                if (slugBodega.length() > 8) slugBodega = slugBodega.substring(0, 8);
                String sugerencia1 = normalizedUsername + "_" + slugBodega;
                String sugerencia2 = normalizedUsername + (bodega != null ? bodega.getIdBodega() : "1");

                throw new RuntimeException("El usuario '" + normalizedUsername + "' ya está en uso por otra tienda. Te sugerimos usar: '" + sugerencia1 + "' o '" + sugerencia2 + "'.");
            }
        }

        try {
            Usuario usuario = new Usuario();
            usuario.setUsername(normalizedUsername);
            usuario.setNombreCompleto(dto.getNombreCompleto() != null && !dto.getNombreCompleto().isBlank() ? dto.getNombreCompleto().trim() : null);
            usuario.setEmail(dto.getEmail() != null && !dto.getEmail().isBlank() ? dto.getEmail().trim().toLowerCase() : null);
            usuario.setPassword(passwordEncoder.encode(dto.getPassword().trim()));
            String pinNuevo = "CAJERO".equals(normalizedRol)
                    ? (dto.getPin() != null && !dto.getPin().isBlank()
                        ? dto.getPin().trim()
                        : (dto.getPassword().trim().matches("^[0-9]{4,6}$") ? dto.getPassword().trim() : null))
                    : null;
            if (pinNuevo != null) {
                usuario.setPin(passwordEncoder.encode(pinNuevo));
            }
            usuario.setRol(normalizedRol);
            usuario.setEstado(true);
            usuario.setFechaCambioClave(OffsetDateTime.now());
            usuario.setBodega(bodega);

            Usuario guardado = usuarioRepository.save(usuario);
            return mapToDTO(guardado);
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            throw new RuntimeException("El nombre de usuario '" + normalizedUsername + "' ya fue registrado simultáneamente. Por favor intenta con otro.");
        }
    }

    @Transactional
    public UsuarioDTO cambiarEstado(Long idUsuario, boolean nuevoEstado, String adminActual) {
        Usuario usuario = usuarioRepository.findById(idUsuario)
                .orElseThrow(() -> new RuntimeException("Usuario no encontrado con ID: " + idUsuario));

        Usuario admin = obtenerUsuarioEnSesion();
        validarMismaBodega(admin, usuario);
        validarPermisoModificacionAdmin(admin, usuario, adminActual);

        if (!nuevoEstado && usuario.getUsername().equalsIgnoreCase(adminActual)) {
            throw new RuntimeException("No puedes desactivar tu propia cuenta de administrador en sesión.");
        }

        if (!nuevoEstado && "admin".equalsIgnoreCase(usuario.getUsername())) {
            throw new RuntimeException("No se puede desactivar la cuenta administradora raíz del sistema.");
        }

        usuario.setEstado(nuevoEstado);
        usuarioRepository.save(usuario);
        userSecurityCacheService.evict(usuario.getUsername());
        return mapToDTO(usuario);
    }

    @Transactional
    public void eliminarUsuario(Long idUsuario, String adminActual) {
        Usuario usuario = usuarioRepository.findById(idUsuario)
                .orElseThrow(() -> new RuntimeException("Usuario no encontrado con ID: " + idUsuario));

        Usuario admin = obtenerUsuarioEnSesion();
        validarMismaBodega(admin, usuario);

        if (usuario.getUsername().equalsIgnoreCase(adminActual)) {
            throw new RuntimeException("No puedes eliminar tu propia cuenta de administrador en sesión.");
        }

        if ("admin".equalsIgnoreCase(usuario.getUsername())) {
            throw new RuntimeException("No se puede eliminar la cuenta administradora central del sistema.");
        }

        if ("SUPERADMIN".equalsIgnoreCase(usuario.getRol())) {
            throw new RuntimeException("No se puede eliminar una cuenta con privilegios SUPERADMIN.");
        }

        if ("ADMIN".equalsIgnoreCase(usuario.getRol()) && (admin == null || !"SUPERADMIN".equalsIgnoreCase(admin.getRol()))) {
            throw new RuntimeException("Solo un Superadministrador puede eliminar cuentas de administradores.");
        }

        // Desalojar inmediatamente de caché de seguridad
        userSecurityCacheService.evict(usuario.getUsername());

        // Eliminar tokens de recuperación de contraseña si existieran
        if (recuperacionClaveRepository != null) {
            recuperacionClaveRepository.deleteByUsuario(usuario);
        }

        usuarioRepository.delete(usuario);
    }

    @Transactional
    public void resetearPassword(Long idUsuario, String nuevaPassword, String adminActual) {
        if (nuevaPassword == null || nuevaPassword.trim().length() < 4 || nuevaPassword.trim().length() > 72) {
            throw new RuntimeException("La nueva contraseña o PIN debe tener entre 4 y 72 caracteres.");
        }

        Usuario usuario = usuarioRepository.findById(idUsuario)
                .orElseThrow(() -> new RuntimeException("Usuario no encontrado con ID: " + idUsuario));

        Usuario admin = obtenerUsuarioEnSesion();
        validarMismaBodega(admin, usuario);
        validarPermisoModificacionAdmin(admin, usuario, adminActual);

        // Seguridad de cuenta raíz: solo 'admin' en persona puede restablecer la contraseña de 'admin'
        if ("admin".equalsIgnoreCase(usuario.getUsername()) && !"admin".equalsIgnoreCase(adminActual)) {
            throw new RuntimeException("Solo la cuenta administradora raíz puede restablecer su propia contraseña.");
        }

        if ("ADMIN".equalsIgnoreCase(usuario.getRol()) && nuevaPassword.trim().length() < 8) {
            throw new RuntimeException("La contraseña de un administrador debe tener al menos 8 caracteres.");
        }

        usuario.setPassword(passwordEncoder.encode(nuevaPassword.trim()));
        if ("CAJERO".equalsIgnoreCase(usuario.getRol()) && nuevaPassword.trim().matches("^[0-9]{4,6}$")) {
            usuario.setPin(passwordEncoder.encode(nuevaPassword.trim()));
        } else {
            usuario.setPin(null);
        }
        usuario.setFechaCambioClave(OffsetDateTime.now());
        usuarioRepository.save(usuario);
        userSecurityCacheService.evict(usuario.getUsername());
    }

    @Transactional
    public UsuarioDTO actualizarEmail(Long idUsuario, String nuevoEmail, String adminActual) {
        return actualizarPerfil(idUsuario, null, nuevoEmail, adminActual);
    }

    @Transactional
    public UsuarioDTO actualizarPerfil(Long idUsuario, String nuevoNombre, String nuevoEmail, String adminActual) {
        Usuario usuario = usuarioRepository.findById(idUsuario)
                .orElseThrow(() -> new RuntimeException("Usuario no encontrado con ID: " + idUsuario));

        Usuario admin = obtenerUsuarioEnSesion();
        validarMismaBodega(admin, usuario);
        validarPermisoModificacionAdmin(admin, usuario, adminActual);

        if (nuevoNombre != null) {
            usuario.setNombreCompleto(nuevoNombre.trim().isEmpty() ? null : nuevoNombre.trim());
        }

        if (nuevoEmail != null) {
            String cleanEmail = nuevoEmail.trim().toLowerCase();
            if (cleanEmail.isEmpty()) {
                usuario.setEmail(null);
            } else {
                if (!cleanEmail.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) {
                    throw new RuntimeException("El formato del correo electrónico no es válido.");
                }
                usuario.setEmail(cleanEmail);
            }
        }

        Usuario guardado = usuarioRepository.save(usuario);
        userSecurityCacheService.evict(usuario.getUsername());
        return mapToDTO(guardado);
    }

    private void validarPermisoModificacionAdmin(Usuario admin, Usuario target, String adminActual) {
        if (target != null && "ADMIN".equalsIgnoreCase(target.getRol())
                && admin != null && !"SUPERADMIN".equalsIgnoreCase(admin.getRol())
                && !target.getUsername().equalsIgnoreCase(adminActual)) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Solo un Superadministrador o el propio administrador puede modificar esta cuenta de administrador."
            );
        }
    }

    private Usuario obtenerUsuarioEnSesion() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName())) {
            return usuarioRepository.findByUsernameIgnoreCase(auth.getName()).orElse(null);
        }
        return null;
    }

    private void validarMismaBodega(Usuario admin, Usuario target) {
        if (admin == null) {
            throw new org.springframework.security.access.AccessDeniedException("Usuario no autenticado.");
        }
        if ("SUPERADMIN".equalsIgnoreCase(admin.getRol())) {
            return; // SUPERADMIN puede gestionar cualquier cuenta del sistema
        }
        if (target != null && "SUPERADMIN".equalsIgnoreCase(target.getRol())) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "No tienes permisos para modificar cuentas con privilegios SUPERADMIN."
            );
        }
        if (admin.getBodega() == null || target == null || target.getBodega() == null ||
                !admin.getBodega().getIdBodega().equals(target.getBodega().getIdBodega())) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "No tienes permisos para modificar usuarios de otra bodega o del sistema central."
            );
        }
    }

    private UsuarioDTO mapToDTO(Usuario u) {
        UsuarioDTO dto = new UsuarioDTO();
        dto.setIdUsuario(u.getIdUsuario());
        dto.setUsername(u.getUsername());
        dto.setNombreCompleto(u.getNombreCompleto());
        dto.setEmail(u.getEmail());
        dto.setRol(u.getRol());
        dto.setEstado(u.getEstado());
        dto.setFechaCambioClave(u.getFechaCambioClave());
        if (u.getBodega() != null) {
            dto.setIdBodega(u.getBodega().getIdBodega());
            dto.setNombreBodega(u.getBodega().getNombreComercial());
            dto.setPlanBodega(u.getBodega().getPlan());
        }
        return dto;
    }
}
