package kz.zhsr.app.controller;

import kz.zhsr.app.dto.wagon.TransferRow;
import kz.zhsr.app.service.ActCancelService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Отмена передачи вагонов (Ф-АКТ-06).
 */
@RestController
public class ActController {

    private final ActCancelService actCancelService;

    public ActController(ActCancelService actCancelService) {
        this.actCancelService = actCancelService;
    }

    /** Отменить передачу вагонов акта с причиной. */
    @PostMapping("/transfers/{id}/cancel")
    public TransferRow cancelTransfer(@PathVariable long id, @RequestBody ActCancelService.CancelBody body)
            throws Exception {
        return actCancelService.cancelTransfer(id, body);
    }

}
