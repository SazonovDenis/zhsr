# Ключи частей приложения для install/build-app, install/build-app-docker, install/build-app-docker-push и
# install/remote-update (подключается через «.»): app, database, events, web - и только они. Без ключей - все части.
#   app      - сервер: образ zhsr-app
#   database - миграции БД: образ zhsr-database
#   events   - рассыльщик уведомлений (бот Telegram): образ zhsr-events
#   web      - фронт и nginx: образ zhsr-nginx

ALL_KEYS="database app events web"
KEYS=${*:-$ALL_KEYS}

for key in $KEYS; do
    case " $ALL_KEYS " in
      *" $key "*) ;;
      *) echo "неизвестный ключ: $key (app, database, events, web)" >&2; exit 1 ;;
    esac
done

# образ и сервис на сервере по ключу
image_of() {
    case $1 in
      app) echo zhsr-app ;;
      database) echo zhsr-database ;;
      events) echo zhsr-events ;;
      web) echo zhsr-nginx ;;
    esac
}
