package kz.zhsr.app.controller;

import kz.zhsr.app.service.telegram.TelegramService;
import kz.zhsr.app.service.telegram.TelegramService.TelegramLink;
import kz.zhsr.app.service.telegram.TelegramService.TelegramState;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Подписка вошедшего сотрудника на уведомления в Telegram: только вызовы {@link TelegramService}. Пути - как в
 * zhsr-web (api/telegram.ts).
 */
@RestController
@RequestMapping("/telegram")
public class TelegramController {

    private final TelegramService telegramService;

    public TelegramController(TelegramService telegramService) {
        this.telegramService = telegramService;
    }

    @GetMapping("/state")
    public TelegramState state() throws Exception {
        return telegramService.state();
    }

    @PostMapping("/link")
    public TelegramLink link() throws Exception {
        return telegramService.link();
    }

    @PostMapping("/unsubscribe")
    public TelegramState unsubscribe() throws Exception {
        return telegramService.unsubscribe();
    }
}
