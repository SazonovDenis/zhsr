# Общее для скриптов install/remote-* (подключается через «.»): адрес сервера и доступ - из .env, ssh, выкладка
# install/base на сервер. Команды на сервере пользователь выполняет в группе docker, sudo - только в remote-setup.
# Доступ: задан DEPLOY_SSH_PASSWORD - по паролю (нужен sshpass), иначе - по ключу DEPLOY_SSH_KEY.

[ -f .env ] || { echo "Нет .env (образец - .env.sample)" >&2; exit 1; }
set -a; . ./.env; set +a

: "${DEPLOY_HOST:?в .env задайте DEPLOY_HOST: адрес сервера или пользователь@адрес}"
DEPLOY_DIR=${DEPLOY_DIR:-/opt/zhsr}
# пользователь из DEPLOY_HOST важнее DEPLOY_SSH_USER
case $DEPLOY_HOST in
  *@*) ;;
  *)
    : "${DEPLOY_SSH_USER:?в .env задайте DEPLOY_SSH_USER или DEPLOY_HOST в виде пользователь@адрес}"
    DEPLOY_HOST=$DEPLOY_SSH_USER@$DEPLOY_HOST
    ;;
esac

if [ -n "$DEPLOY_SSH_PASSWORD" ]; then
    command -v sshpass > /dev/null || { echo "Нет sshpass: sudo apt-get install sshpass" >&2; exit 1; }
    # sshpass -e берёт пароль из SSHPASS: в списке процессов пароля нет
    export SSHPASS="$DEPLOY_SSH_PASSWORD"
    SSH_AUTH="sshpass -e ssh -o PreferredAuthentications=password,keyboard-interactive -o NumberOfPasswordPrompts=1"
else
    : "${DEPLOY_SSH_KEY:?в .env задайте DEPLOY_SSH_PASSWORD (пароль) или DEPLOY_SSH_KEY (путь к ssh-ключу)}"
    # ~ в пути к ключу из .env оболочка не раскрывает
    DEPLOY_SSH_KEY=$(eval echo "$DEPLOY_SSH_KEY")
    [ -f "$DEPLOY_SSH_KEY" ] || { echo "Нет ssh-ключа $DEPLOY_SSH_KEY" >&2; exit 1; }
    SSH_AUTH="ssh -i $DEPLOY_SSH_KEY"
fi

# локаль машины разработчика ssh передаёт на сервер, а там её может не быть - предупреждения; C.UTF-8 есть везде
SSH="env LC_ALL=C.UTF-8 $SSH_AUTH -o StrictHostKeyChecking=accept-new $DEPLOY_HOST"

echo "Сервер: $DEPLOY_HOST, каталог: $DEPLOY_DIR"

# Пакет install/base -> каталог на сервере: каждый раз текущий, чтобы сервер не отставал от образов; .env на сервере
# не трогается
sync_base() {
    echo '--- пакет -> сервер'
    tar -C install/base -cf - . | $SSH "tar -C '$DEPLOY_DIR' -xf -"
}

# Команда $1 на сервере под sudo. При доступе по паролю sudo получает тот же пароль через stdin; если sudo пароль
# не спрашивает, пароль никто не читает
remote_sudo() {
    if [ -n "$DEPLOY_SSH_PASSWORD" ]; then
        printf '%s\n' "$DEPLOY_SSH_PASSWORD" | $SSH "sudo -S -p '' $1"
    else
        $SSH "sudo $1"
    fi
}
