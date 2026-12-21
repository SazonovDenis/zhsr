package kz.zhsr.app.dto.composition;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * Данные вагонов состава на момент.
 */
@Getter
@Setter
public class CompositionMoment {
    /** вагоны на момент */
    private List<CompositionMomentWagon> wagons = new ArrayList<>();
    /** id проводников бригады рейса, у которых на момент категория «старший проводник» */
    private List<Long> seniors = new ArrayList<>();
}
