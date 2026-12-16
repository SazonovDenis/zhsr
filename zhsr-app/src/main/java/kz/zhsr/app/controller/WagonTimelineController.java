package kz.zhsr.app.controller;

import kz.zhsr.app.dto.timeline.WagonTimeline;
import kz.zhsr.app.service.WagonTimelineService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Таймлайн вагонов: события (прицепка, отцепка, передача) и расположения вагонов за период.
 */
@RestController
public class WagonTimelineController {

    private final WagonTimelineService timelineService;

    public WagonTimelineController(WagonTimelineService timelineService) {
        this.timelineService = timelineService;
    }

    /** Таймлайн выбранных вагонов, вагонов рейса или вагонов поезда сейчас. */
    @GetMapping("/wagon-timeline")
    public WagonTimeline timeline(WagonTimelineService.Query query) throws Exception {
        return timelineService.timeline(query);
    }
}
