package kz.zhsr.app.dto.trip;

import kz.zhsr.app.dto.ref.UserRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Начальник поезда и ПЭМ рейса и кем их можно заменить (GET /trips/{id}/crew-duties). До отправления (статус «план»)
 * замена - план: она действует с планового отправления; после - факт: с времени, которое укажет пользователь.
 */
@Getter
@Setter
public class TripCrewDuties {
    private long trip;
    /** статус рейса - константы TripStatus */
    private long tripStatusType;
    /** показан план: смена записывается без времени, действует с планового отправления */
    private boolean plan;
    private OffsetDateTime plannedDt;
    private OffsetDateTime departedDt;
    private OffsetDateTime arrivedDt;
    /** время последней смены после отправления, которую можно отменить; null - смен не было */
    private OffsetDateTime lastChangeDt;
    /** почему пользователь не может менять; null - может */
    private String readonlyReason;
    /** станции рейса - остановки маршрута по порядку: из них выбирают, чьих сотрудников показать */
    private List<Long> stations = List.of();
    /** время стоянки на станциях рейса по расписанию, по порядку stations */
    private List<OffsetDateTime> stopTimes = List.of();
    /** начальник поезда и ПЭМ, в этом порядке */
    private List<Duty> duties = List.of();
    /** кого можно назначить: сотрудники с ролью начальника поезда или ПЭМ и занимающие должность сейчас, по ФИО */
    private List<CrewDutyCandidate> candidates = List.of();

    /**
     * Должность в бригаде рейса.
     */
    @Getter
    @Setter
    public static class Duty {
        /** должность - константы CrewDuty */
        private long crewDutyType;
        /** кто на должности сейчас; null - не назначен */
        private UserRef usr;
        /** должность рейсу не требуется: строка бригады без сотрудника; usr при этом null */
        private boolean notRequired;
        /** с какого времени на должности; null - не отправился или с отправления */
        private OffsetDateTime dbeg;
    }
}
