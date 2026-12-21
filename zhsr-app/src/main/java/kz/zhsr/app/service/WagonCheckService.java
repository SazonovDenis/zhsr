package kz.zhsr.app.service;

import kz.zhsr.app.auth.CurrentUserService;
import kz.zhsr.app.dto.composition.WagonCheck;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Проверка отцепки и передачи по вагонам перед сохранением: каждый вагон - пробным выполнением той же операции, что у
 * сохранения ({@link DryRun}). Отказ - блокер вагона: окно показывает то, что отклонит сохранение, а правила записаны
 * только у операции.
 */
@Service
public class WagonCheckService {

    private final CurrentUserService currentUserService;
    private final CompositionService compositionService;
    private final TransferService transferService;
    private final DryRun dryRun;

    public WagonCheckService(CurrentUserService currentUserService, CompositionService compositionService,
                             TransferService transferService, DryRun dryRun) {
        this.currentUserService = currentUserService;
        this.compositionService = compositionService;
        this.transferService = transferService;
        this.dryRun = dryRun;
    }

    /** Отцепка вагонов (POST /trip-routes/{id}/detach-check): каждый вагон - отдельной пробной отцепкой. */
    public List<WagonCheck> detach(long tripRoute, CompositionService.ChangeBody body) throws Exception {
        currentUserService.get();
        List<WagonCheck> res = new ArrayList<>();
        for (Long wagon : body.wagons() == null ? List.<Long>of() : body.wagons()) {
            if (wagon == null) {
                continue;
            }
            CompositionService.ChangeBody one = new CompositionService.ChangeBody(List.of(wagon), null, body.fact(),
                    body.time(), body.routeStation(), body.seq(), body.comment(), body.responsibleUsrs());
            res.add(check(wagon, dryRun.refusal(() -> compositionService.detach(tripRoute, one))));
        }
        return res;
    }

    /** Передача вагонов (POST /transfers/check): каждый вагон - отдельной пробной передачей. */
    public List<WagonCheck> transfer(TransferService.TransferBody body) throws Exception {
        currentUserService.get();
        List<WagonCheck> res = new ArrayList<>();
        for (TransferService.WagonItem item : body.wagons() == null ? List.<TransferService.WagonItem>of()
                : body.wagons().stream().filter(Objects::nonNull).toList()) {
            TransferService.TransferBody one = new TransferService.TransferBody(body.fromStation(), body.fromDepot(),
                    body.fromYard(), body.toStation(), body.toDepot(), body.toYard(), body.fact(), body.dt(),
                    body.transferredByUsr(), body.receivedByUsr(), body.comment(), List.of(item),
                    body.responsibleUsrs());
            res.add(check(item.wagon(), dryRun.refusal(() -> transferService.create(one))));
        }
        return res;
    }

    private static WagonCheck check(long wagon, Msg refusal) {
        WagonCheck res = new WagonCheck();
        res.setWagon(wagon);
        if (refusal != null) {
            res.setBlockers(List.of(refusal.json()));
        }
        return res;
    }
}
