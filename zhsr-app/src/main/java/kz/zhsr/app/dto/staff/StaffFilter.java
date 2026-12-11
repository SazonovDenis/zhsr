package kz.zhsr.app.dto.staff;

import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * Фильтр списка сотрудников.
 *
 * @param search       часть ФИО, логина или телефона
 * @param organization id организации сотрудника (usr.organization)
 * @param branch       id филиала сотрудника: явного или филиала его участка
 * @param section      id участка принадлежности: явного или участка станции, депо или парка отстоя
 * @param trip         id рейса: сотрудник в бригаде этого рейса
 * @param train        id поезда: сотрудник в бригаде рейса этого поезда в статусе «план» или «выполняется»
 * @param recent       true - «недавно добавленные»: только администратору, только включённые сотрудники, период -
 *                     createdFrom и createdTo
 * @param createdFrom  заведены с этой даты включительно; null - без ограничения
 * @param createdTo    заведены по эту дату включительно; null - без ограничения
 */
public record StaffFilter(String search, Long organization, Long branch, Long section, Long trip, Long train,
                          boolean recent,
                          @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
                          @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo) {
}
