package zw.co.zimfete.afs.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/** Single login from application.properties: the system holds member IDs and money, so it is not left open. */
@Configuration
@EnableConfigurationProperties(AfsProperties.class)
public class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(a -> a.requestMatchers("/css/**", "/logo.png", "/login").permitAll().anyRequest().authenticated())
                .formLogin(f -> f.loginPage("/login").defaultSuccessUrl("/", false).permitAll())
                .exceptionHandling(e -> e.accessDeniedHandler((request, response, denied) -> {
                    if ("POST".equals(request.getMethod()) && (request.getServletPath().equals("/import")
                            || request.getServletPath().equals("/import/old-register"))
                            && denied instanceof org.springframework.security.web.csrf.CsrfException) {
                        request.getSession().setAttribute("districtUploadError", "The upload was not imported because your session or security token expired. Refresh this page, select the branch and file, and upload again.");
                        response.sendRedirect(request.getContextPath() + "/import");
                    } else response.sendError(403, "Access denied");
                }))
                .logout(l -> l.logoutSuccessUrl("/login?logout").permitAll());
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService users(AfsProperties props, PasswordEncoder encoder) {
        return new InMemoryUserDetailsManager(User.withUsername(props.login().username())
                .password(encoder.encode(props.login().password())).roles("AFM").build());
    }
}
