package kz.zhsr.app;

import kz.kis.kisdbtools.config.*;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.*;
import org.springframework.boot.autoconfigure.security.servlet.*;
import org.springframework.context.annotation.*;

/**
 * Сервер zhsr: REST API для zhsr-web. Фронт ходит на /api/.... Компоненты - свои и общие с zhsr-events (zhsr-core).
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class,
        scanBasePackages = {"kz.zhsr.app", "kz.zhsr.core"})
@Import(DbToolsConfig.class)
public class ZhsrApplication {
    public static void main(String[] args) {
        SpringApplication.run(ZhsrApplication.class, args);
    }
}
