package kz.zhsr.app.controller;

import kz.zhsr.app.constants.BoardKind;
import kz.zhsr.app.dto.board.Board;
import kz.zhsr.app.dto.board.BoardStation;
import kz.zhsr.app.dto.board.BoardTrain;
import kz.zhsr.app.dto.board.BoardTrip;
import kz.zhsr.app.dto.board.BoardWagon;
import kz.zhsr.app.service.board.BoardService;
import kz.zhsr.app.service.telegram.TelegramService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Онлайн-табло поездов: открыто без входа, только чтение; только вызов {@link BoardService}.
 */
@RestController
@RequestMapping("/public/board")
public class BoardController {

    private final BoardService boardService;
    private final TelegramService telegramService;

    public BoardController(BoardService boardService, TelegramService telegramService) {
        this.boardService = boardService;
        this.telegramService = telegramService;
    }

    /** Станции с остановкой пассажирских поездов. */
    @GetMapping("/stations")
    public List<BoardStation> stations() throws Exception {
        return boardService.stations();
    }

    /** Ближайшая к точке станция: x - долгота, y - широта. */
    @GetMapping("/nearest")
    public BoardStation nearest(@RequestParam double x, @RequestParam double y) throws Exception {
        return boardService.nearest(x, y);
    }

    /** Табло станции по её коду; kind: 1 - отправление, 2 - прибытие. */
    @GetMapping
    public Board board(@RequestParam String station, @RequestParam(defaultValue = "" + BoardKind.DEPARTURE) int kind)
            throws Exception {
        return boardService.board(station, kind);
    }

    /** Карточка поезда. */
    @GetMapping("/trips/{id}")
    public BoardTrip trip(@PathVariable long id) throws Exception {
        return boardService.trip(id);
    }

    /** Поезда в пути с положением. */
    @GetMapping("/trains")
    public List<BoardTrain> trains() throws Exception {
        return boardService.trains();
    }

    /** Бот уведомлений о рейсе: кнопка «Получать уведомления в Telegram». */
    @GetMapping("/telegram")
    public TelegramService.TelegramBot telegram() {
        return telegramService.bot();
    }

    /** Рейс вагона по номеру вагона. */
    @GetMapping("/wagon")
    public BoardWagon wagon(@RequestParam String number) throws Exception {
        return boardService.wagon(number);
    }

}
