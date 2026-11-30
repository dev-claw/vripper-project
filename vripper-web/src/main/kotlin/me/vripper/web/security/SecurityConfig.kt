package me.vripper.web.security

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpStatus
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.HttpStatusEntryPoint
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher

@Configuration
@EnableWebSecurity
class SecurityConfig {

    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        val matcher = PathPatternRequestMatcher.withDefaults()
        http
            .authorizeHttpRequests {
                it
                    .requestMatchers("/login", "/error").permitAll()
                    .anyRequest().authenticated()
            }
            .formLogin { it.permitAll() }
            .logout { it.logoutRequestMatcher(matcher.matcher("/logout")) }
            .csrf { it.disable() }
            .exceptionHandling {
                it
                    .defaultAuthenticationEntryPointFor(
                        HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        matcher.matcher("/api/**"),
                    )
                    .defaultAuthenticationEntryPointFor(
                        HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        matcher.matcher("/ws/**"),
                    )
            }
        return http.build()
    }
}
