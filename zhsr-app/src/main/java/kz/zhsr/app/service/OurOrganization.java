package kz.zhsr.app.service;

import jakarta.annotation.PostConstruct;
import kz.kis.kiscore.model.DbRec;
import kz.kis.kisdbtools.repository.Db;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Наша организация - организация сотрудников, которые работают в рейсах (db_info.organization). Её задаёт администратор.
 * Загружается при старте приложения и после смены администратором ({@link #reload}). Нужна там, где выбираются только
 * наши сотрудники: бригада рейса, исполнитель заявки, ответственный за вагон в рейсе.
 */
@Component
public class OurOrganization {

    private final Db db;
    private volatile Long id;

    public OurOrganization(Db db) {
        this.db = db;
    }

    @PostConstruct
    public void reload() {
        try {
            List<DbRec> rows = db.loadList("db_info", null);
            id = rows.size() == 1 ? rows.get(0).getLong("organization") : null;
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось загрузить нашу организацию", e);
        }
    }

    /**
     * Загруженная организация; пока не задана, читается из БД заново: данные могли загрузиться после старта
     * приложения (пересоздание БД), и ждать перезапуска не нужно.
     */
    private Long current() {
        if (id == null) {
            reload();
        }
        return id;
    }

    /** id нашей организации; не задана - ошибка 409: администратор указывает её в администрировании. */
    public long id() {
        Long res = current();
        if (res == null) {
            throw ApiException.conflict("Не задана наша организация: её указывает администратор");
        }
        return res;
    }

    /** Организация сотрудника - наша. */
    public boolean isOurs(Long organization) {
        return organization != null && organization.equals(current());
    }
}
