package kz.zhsr.events;

import kz.kis.kisdbtools.config.DbToolsConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Рассыльщик уведомлений zhsr: бот Telegram ({@link TgBot}), отправка очереди сообщений ({@link TgDispatcher}),
 * уведомления пассажирам о начале рейса ({@link TripDepartedJob}). Работает только с БД. Компоненты - свои и общие с
 * zhsr-app (zhsr-core).
 */
@SpringBootApplication(scanBasePackages = {"kz.zhsr.events", "kz.zhsr.core"})
@Import(DbToolsConfig.class)
@EnableScheduling
public class ZhsrEventsApplication {
    public static void main(String[] args) {
        SpringApplication.run(ZhsrEventsApplication.class, args);
    }
}
