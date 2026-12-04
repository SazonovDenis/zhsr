package kz.zhsr.app.dto.check;

import lombok.Getter;
import lombok.Setter;

/**
 * Шаблон чек-листа (check_list_template).
 */
@Getter
@Setter
public class CheckTemplateRow {
    private long id;
    private String textRu;
    private String textKk;
    private String textEn;
    /** пометка шаблона; null - без пометки */
    private String code;
    /** что проверяют: константы CheckObject */
    private int checkObject;
    private int sortOrder;
    private boolean disabled;
    /** правила шаблона (check_list_template_norm): неисправность заявки на весь чек-лист; null - заявки по пунктам */
    private Long faultType;
    /** правила шаблона: сравнивать с прошлым чек-листом вагона */
    private boolean comparePrevious;
}
