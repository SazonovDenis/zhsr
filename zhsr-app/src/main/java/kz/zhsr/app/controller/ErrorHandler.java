package kz.zhsr.app.controller;

import kz.zhsr.app.service.ApiException;
import kz.zhsr.app.service.DbErrors;
import kz.zhsr.app.service.Msg;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * Ошибки - в виде {"message": "...", "params": {...}}: message - ключ сообщения (русский текст с подстановками {имя}),
 * params - значения подстановок ({@link Msg#json}); фронт переводит ключ, подставляет значения и показывает
 * пользователю.
 */
@RestControllerAdvice
public class ErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(ErrorHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> api(ApiException e) {
        return ResponseEntity.status(e.getStatus()).body(e.getMsg().json());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> denied(AccessDeniedException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Msg.of("Недостаточно прав").json());
    }

    // параметр запроса не разбирается: число не число, дата не дата; в тексте - имена параметров и их значения
    @ExceptionHandler(BindException.class)
    public ResponseEntity<Map<String, Object>> badParam(BindException e) {
        log.warn("Неверный параметр запроса: {}", e.getMessage());
        String params = e.getFieldErrors().stream()
                .map(f -> f.getField() + "=" + f.getRejectedValue())
                .collect(Collectors.joining(", "));
        return badParam(params);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> badParam(MethodArgumentTypeMismatchException e) {
        log.warn("Неверный параметр запроса: {}", e.getMessage());
        return badParam(e.getName() + "=" + e.getValue());
    }

    private static ResponseEntity<Map<String, Object>> badParam(String params) {
        Msg msg = params.isEmpty()
                ? Msg.of("Неверный параметр запроса")
                : Msg.of("Неверный параметр запроса: {params}", "params", params);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(msg.json());
    }

    // тело запроса не разбирается: не JSON, дробное число в целом поле и т. п.
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> badBody(HttpMessageNotReadableException e) {
        log.warn("Неверное тело запроса: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Msg.of("Неверные данные запроса").json());
    }

    // фото больше предела spring.servlet.multipart (application.properties)
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> tooLarge(MaxUploadSizeExceededException e) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(Msg.of("Файл слишком большой: фото - до 20 МБ, все фото запроса - до 110 МБ").json());
    }

    // нарушенное ограничение БД, не перехваченное в сервисе (например, на удаляемую запись ссылаются) - сообщением
    // для пользователя (DbErrors); остальное - внутренняя ошибка
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> other(Exception e) {
        if (DbErrors.translate(e) instanceof ApiException api) {
            log.warn("Нарушено ограничение БД: {}", api.getMessage());
            return api(api);
        }
        log.error("Ошибка запроса", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Msg.of("Внутренняя ошибка сервера").json());
    }

}
