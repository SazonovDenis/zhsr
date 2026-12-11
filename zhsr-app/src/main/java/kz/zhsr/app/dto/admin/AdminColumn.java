package kz.zhsr.app.dto.admin;

import java.util.List;

/**
 * Поле таблицы администрирования: из него фронт строит колонку таблицы и поле формы.
 *
 * @param name      имя колонки в БД; оно же поле строки
 * @param title     заголовок на русском
 * @param type      вид значения: TEXT, INT, DECIMAL, BOOL, DATE, REF
 * @param required  обязательно для заполнения
 * @param maxLength наибольшая длина строки (TEXT); null - не ограничена
 * @param ref       таблица, на которую ссылается поле (REF): варианты - GET /admin/options/{ref}; текст значения в строке -
 *                  поле {@code <name>_text}
 * @param listed    показывается колонкой в таблице; false - только в форме
 * @param dict      словарь в памяти фронта (DictManager, константы кода, без таблицы) для целого поля (INT): форма
 *                  предлагает выбор из него; null - любое число
 * @param allowed   допустимые значения поля dict: сервер другие не принимает; null - любые
 */
public record AdminColumn(String name, String title, String type, boolean required, Integer maxLength, String ref,
                          boolean listed, String dict, List<Integer> allowed) {
}
