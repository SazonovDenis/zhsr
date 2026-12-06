package kz.zhsr.app.dto.trip;

import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * Сотрудник для должности начальника поезда или ПЭМ в диалоге смены: сотрудник-ссылка, его занятость
 * ({@link StaffCandidate}) и откуда он. Занятые видны с пометкой, назначить их не даёт сервер.
 */
@Getter
@Setter
public class CrewDutyCandidate extends StaffCandidate {
    /** роли сотрудника (RoleType): показываются под ФИО */
    private List<Long> roles = List.of();
    /** должности сотрудника в бригаде этого рейса сейчас (CrewDuty); пусто - не в бригаде; у сотрудника их может быть
     * несколько: проводник остаётся проводником, когда его назначают начальником поезда */
    private List<Long> crewDutyTypes = List.of();
    /** станции рейса (остановки маршрута), в узле которых (станция или её участок) сотрудник находится сейчас по фактическому
     * расположению (SectionService.staff); пусто - ни в одном */
    private List<Long> depotStations = List.of();
}
