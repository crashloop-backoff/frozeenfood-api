package com.lezzat.b2b2c.frozenfood.security;

import com.lezzat.b2b2c.frozenfood.entity.Order;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Helper terpusat untuk verifikasi otorisasi tingkat objek (IDOR/BOLA guard)
 * pada sumber daya yang terikat dengan Order (Order, Nota PDF, Payment, Delivery).
 */
@Component
public class AccessControlHelper {

    public boolean isAdmin(Authentication authentication) {
        if (authentication == null || authentication.getAuthorities() == null) {
            return false;
        }
        return authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equalsIgnoreCase(a.getAuthority()));
    }

    public void assertOrderOwnerOrAdmin(Order order, Authentication authentication) {
        Authentication effectiveAuth = authentication != null
                ? authentication
                : SecurityContextHolder.getContext().getAuthentication();

        if (effectiveAuth == null || !effectiveAuth.isAuthenticated()
                || effectiveAuth.getName() == null || effectiveAuth.getName().isBlank()
                || "anonymousUser".equalsIgnoreCase(effectiveAuth.getName())) {
            throw new AccessDeniedException("Anda harus masuk terlebih dahulu untuk mengakses data pesanan ini.");
        }

        if (isAdmin(effectiveAuth)) {
            return;
        }

        String ownerEmail = (order != null && order.getCustomer() != null)
                ? order.getCustomer().getEmail()
                : null;

        if (ownerEmail == null || !ownerEmail.equalsIgnoreCase(effectiveAuth.getName())) {
            throw new AccessDeniedException("Anda tidak memiliki izin untuk mengakses data pesanan ini.");
        }
    }

    public void assertOrderOwnerOrAdmin(Order order) {
        assertOrderOwnerOrAdmin(order, SecurityContextHolder.getContext().getAuthentication());
    }
}
