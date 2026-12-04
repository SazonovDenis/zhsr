package kz.zhsr.app.dto.check;

import kz.zhsr.app.dto.ref.CheckTemplateRef;
import kz.zhsr.app.dto.ref.WagonRef;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * Последний чек-лист вагона по шаблону и недостача в нём - готовность вагона к рейсу.
 */
@Getter
@Setter
public class CheckListShortage {
    private long id;
    private CheckTemplateRef checkListTemplate;
    private WagonRef wagon;
    private OffsetDateTime createdDt;
    /** сколько чисел ниже нижней границы; 0 - недостачи нет */
    private int shortageCount;
}
