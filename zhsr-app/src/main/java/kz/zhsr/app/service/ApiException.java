package kz.zhsr.app.service;

import org.springframework.http.HttpStatus;

/**
 * Ошибка, которую видит пользователь: сообщение ({@link Msg} - ключ и подстановки) уходит на фронт со своим
 * HTTP-статусом (см. {@code ErrorHandler}); фронт переводит ключ и подставляет значения. Текст исключения - русский
 * текст сообщения с подставленными значениями, для журнала.
 * <p>
 * Фабрики принимают ключ и подстановки попарно, как {@link Msg#of}: {@code conflict("Вагон {number} не в поезде",
 * "number", number)}; момент - {@code OffsetDateTime}, не готовый текст.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final Msg msg;

    public ApiException(HttpStatus status, Msg msg) {
        super(msg.text());
        this.status = status;
        this.msg = msg;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public Msg getMsg() {
        return msg;
    }

    public static ApiException badRequest(String key, Object... nameValues) {
        return badRequest(Msg.of(key, nameValues));
    }

    public static ApiException badRequest(Msg msg) {
        return new ApiException(HttpStatus.BAD_REQUEST, msg);
    }

    public static ApiException unauthorized(String key, Object... nameValues) {
        return new ApiException(HttpStatus.UNAUTHORIZED, Msg.of(key, nameValues));
    }

    public static ApiException forbidden(String key, Object... nameValues) {
        return forbidden(Msg.of(key, nameValues));
    }

    public static ApiException forbidden(Msg msg) {
        return new ApiException(HttpStatus.FORBIDDEN, msg);
    }

    public static ApiException notFound(String key, Object... nameValues) {
        return new ApiException(HttpStatus.NOT_FOUND, Msg.of(key, nameValues));
    }

    /**
     * 406: сотрудник должен сменить пароль - фронт переходит на страницу смены пароля.
     */
    public static ApiException passwordChangeRequired() {
        return new ApiException(HttpStatus.NOT_ACCEPTABLE, Msg.of("Смените пароль"));
    }

    /**
     * 409: изменение противоречит данным - значение уже есть, запись используется.
     */
    public static ApiException conflict(String key, Object... nameValues) {
        return conflict(Msg.of(key, nameValues));
    }

    public static ApiException conflict(Msg msg) {
        return new ApiException(HttpStatus.CONFLICT, msg);
    }

}
