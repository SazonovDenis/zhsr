package kz.zhsr.app.dto.check;

import lombok.Getter;
import lombok.Setter;

import kz.zhsr.app.dto.ref.CheckTemplateRef;
import kz.zhsr.app.dto.ref.RequestRef;
import kz.zhsr.app.dto.ref.TripRouteRef;
import kz.zhsr.app.dto.ref.UserRef;
import kz.zhsr.app.dto.ref.WagonRef;

import java.time.OffsetDateTime;

/**
 * Проверка по чек-листу - строка списка и основа карточки (check_list).
 */
@Getter
@Setter
public class CheckListRow {
    private long id;
    private CheckTemplateRef checkListTemplate;
    private WagonRef wagon;
    /** маршрут рейса: у проверки вагона - в котором вагон ехал; null - без рейса */
    private TripRouteRef tripRoute;
    private UserRef usr;
    private UserRef createdByUsr;
    private OffsetDateTime createdDt;
    private OffsetDateTime completedDt;
    /** заявка на весь чек-лист; null - заявки на весь чек-лист нет */
    private RequestRef repairRequest;
    /** число нарушений */
    private int violationCount;
    /** число созданных заявок */
    private int requestCount;
    /** акт передачи, который обнулил имущество вагона этим чек-листом; null - чек-лист составлен сотрудником */
    private Long transferAct;
}
