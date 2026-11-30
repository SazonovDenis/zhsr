package kz.zhsr.app.dto.train;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * Данные вагонов состава поезда на момент (Ф-ПОЕ-02).
 */
@Getter
@Setter
public class TrainMoment {
    /** вагоны на момент */
    private List<TrainMomentWagon> wagons = new ArrayList<>();
    /** id проводников бригады рейса, у которых на момент категория «старший проводник»; без рейса пусто */
    private List<Long> seniors = new ArrayList<>();
}
