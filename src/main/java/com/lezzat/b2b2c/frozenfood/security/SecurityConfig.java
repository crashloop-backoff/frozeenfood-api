package com.lezzat.b2b2c.frozenfood.security;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.servlet.http.HttpServletResponse;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity // Mengizinkan penggunaan @PreAuthorize di Controller
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;

    // Origin frontend yang diizinkan, dipisah koma. Default: Next.js lokal.
    // Ubah lewat application.yml: lezzat.cors.allowed-origins
    @Value("${lezzat.cors.allowed-origins:http://localhost:3000,http://127.0.0.1:3000}")
    private String[] allowedOrigins;

    // Inject sang Satpam yang udah lu buat
    public SecurityConfig(JwtAuthenticationFilter jwtAuthFilter) {
        this.jwtAuthFilter = jwtAuthFilter;
    }

    // 1. Hukum Kriptografi Password
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    // 2. Mesin Sentral Autentikasi
    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authConfig) throws Exception {
        return authConfig.getAuthenticationManager();
    }

    // 3. Aturan CORS: izinkan frontend (browser) memanggil API ini
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();

        // Ganti baris setAllowedOrigins menjadi setAllowedOriginPatterns seperti ini:
        config.setAllowedOriginPatterns(List.of("http://localhost:3000", "https://*.trycloudflare.com"));

        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of("Content-Disposition", "Authorization")); // agar nama file nota terbaca
                                                                                   // frontend
        config.setAllowCredentials(false); // token lewat header Authorization, bukan cookie

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    // 4. Konstitusi Utama API (The Security Filter Chain)
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(Customizer.withDefaults())
                // Pastikan header keamanan termasuk X-Content-Type-Options: nosniff selalu
                // aktif (termasuk /uploads/**)
                .headers(headers -> headers.contentTypeOptions(Customizer.withDefaults()))
                // MATIKAN CSRF: API kita menggunakan token JWT murni, bukan session berbasis
                // browser
                .csrf(AbstractHttpConfigurer::disable)
                // Aturan Rute (Routing Rules)
                .authorizeHttpRequests(auth -> auth
                        // Preflight CORS dari browser harus lolos tanpa token
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        // Zona Publik: Siapapun boleh masuk (Login, Register)
                        .requestMatchers("/api/auth/**").permitAll()
                        // Zona Khusus: Hanya boleh diakses oleh Admin
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/chats/admin", "/api/chats/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/customers/me", "/api/customers/me/**").authenticated()
                        .requestMatchers("/api/customers", "/api/customers/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/orders").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PATCH, "/api/orders/*/status").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/orders/checkout", "/api/orders/retail")
                        .hasAnyRole("B2C", "B2B")
                        .requestMatchers(HttpMethod.GET, "/api/deliveries").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PATCH, "/api/deliveries/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/deliveries/rute").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/deliveries/rencana-otomatis").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/deliveries/rencana-otomatis/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/deliveries/rencana-otomatis/simulasi").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/deliveries/trips").hasRole("ADMIN")
                        .requestMatchers("/api/deliveries/trips/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/deliveries/*/selesai").hasRole("ADMIN")
                        .requestMatchers("/api/deliveries/kalibrasi").hasRole("ADMIN")
                        .requestMatchers("/api/deliveries/kalibrasi/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/deliveries/metrik").hasRole("ADMIN")
                        .requestMatchers("/api/reports/**").hasRole("ADMIN")
                        .requestMatchers("/api/inventory", "/api/inventory/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/deliveries/slot").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/deliveries/*/tracking").authenticated()
                        // Zona Hibrid: Katalog produk hanya GET yang publik; mutasi produk wajib ADMIN
                        .requestMatchers(HttpMethod.GET, "/api/products", "/api/products/**").permitAll()
                        .requestMatchers("/api/products/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/payments/callback").permitAll()
                        .requestMatchers("/uploads/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        // Default Hukum Sapu Jagat: Sisa endpoint lainnya WAJIB bawa Token JWT
                        .anyRequest().authenticated())
                // Bedakan 401 (belum login / token expired) dengan 403 (role tidak mencukupi)
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.getWriter().write(
                                    "{\"status\":401,\"message\":\"Sesi Anda tidak valid atau telah berakhir. Silakan masuk kembali.\"}");
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.getWriter().write(
                                    "{\"status\":403,\"message\":\"Anda tidak memiliki izin untuk mengakses sumber daya ini.\"}");
                        }))
                // MATIKAN SESSION: Arsitektur REST API murni tidak mengingat state (Stateless)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // TEMPATKAN SATPAM: Pasang JwtAuthenticationFilter lu tepat sebelum filter
                // bawaan Spring
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    // 5. Static Resource Handler untuk menampilkan foto profil yang diunggah ke
    // folder uploads/
    @Bean
    public WebMvcConfigurer uploadResourceConfigurer() {
        return new WebMvcConfigurer() {
            @Override
            public void addResourceHandlers(ResourceHandlerRegistry registry) {
                registry.addResourceHandler("/uploads/**")
                        .addResourceLocations("file:uploads/");
            }
        };
    }

}
