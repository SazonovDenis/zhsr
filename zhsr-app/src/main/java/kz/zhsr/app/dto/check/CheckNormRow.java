package kz.zhsr.app.dto.check;

import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Норматив пункта чек-листа (check_list_item_norm) и допустимые варианты ответа.
 */
@Getter
@Setter
public class CheckNormRow {
    private long id;
    private long checkListTemplateItem;
    /** тип вагона; null - для всех типов вагона */
    private Long wagonType;
    private boolean required;
    private BigDecimal numMin;
    private BigDecimal numMax;
    /** база расчёта границ по вагону: константы EquipBasis; null - границы заданы вручную */
    private Integer basis;
    private BigDecimal quantityPerBasis;
    /** способ сравнения: константы EquipQuantityKind; задан вместе с базой расчёта */
    private Integer quantityKind;
    private BigDecimal headTailExtra;
    /** норма текстом, как в приказе */
    private String normText;
    private boolean critical;
    /** неисправность заявки по нарушению; null - нарушение без заявки */
    private Long faultType;
    private OffsetDateTime dbeg;
    private OffsetDateTime dend;
    /** допустимые варианты ответа (check_list_item_norm_value) */
    private List<Long> checkDictValues = List.of();
}
