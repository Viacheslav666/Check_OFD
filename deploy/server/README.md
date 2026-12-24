# Центр ОФД на сервере 192.168.31.196 (ansible-main)

Состав: `ofd-marking-server` (порт **18443**) + `ofd-marking-db` (PostgreSQL 16, **без** публикации 5432 — он занят `esp-monitor-db-1`).
Образ: `ghcr.io/viacheslav666/check_ofd:<IMAGE_TAG>`, собирается GitHub Actions (`.github/workflows/build-and-deploy.yml`).
Второй `esp-monitor` и Matrix здесь не поднимаются.

Файлы каталога:

| Файл | Назначение |
|---|---|
| `docker-compose.yml` | db + server |
| `.env.example` | шаблон настроек, копируется в `.env` |
| `.env` | реальные секреты, в git не попадает |

## 1. Первая установка в `/opt/check-ofd`

```bash
# пользователь slava должен иметь доступ к docker (группа docker)
sudo mkdir -p /opt/check-ofd && sudo chown "$USER": /opt/check-ofd
cd /opt/check-ofd

# взять файлы из репозитория (ветка release/pilot-2.3)
git clone --depth 1 --branch release/pilot-2.3 https://github.com/Viacheslav666/Check_OFD.git /tmp/Check_OFD
cp /tmp/Check_OFD/deploy/server/{docker-compose.yml,.env.example,.gitignore} .

cp .env.example .env && chmod 600 .env
# заполнить DB_PASSWORD и CENTER_SECRETS_KEY:
openssl rand -hex 24                 # -> DB_PASSWORD
openssl rand -base64 32 | tr -d '\n'  # -> CENTER_SECRETS_KEY
nano .env
```

Если пакет `ghcr.io/viacheslav666/check_ofd` приватный, сначала войти в GHCR токеном с правом `read:packages`:

```bash
echo "$GHCR_READ_TOKEN" | docker login ghcr.io -u Viacheslav666 --password-stdin
```

Запуск:

```bash
cd /opt/check-ofd
docker compose pull
docker compose up -d
docker compose ps
```

`CENTER_SECRETS_KEY` после первого запуска **не менять**: им зашифрованы токены агентов в БД.

## 2. Проверка центра

```bash
curl -fsS http://127.0.0.1:18443/api/health        # {"status":"UP",...}
docker compose logs --tail=100 server
docker inspect ofd-marking-server --format '{{.State.Health.Status}} {{.HostConfig.Memory}}'
docker port ofd-marking-db                          # пусто — 5432 наружу не открыт
```

## 3. Проверка связи с агентами на виртуалках

С сервера (агент `/agent/v1/health` токена не требует):

```bash
curl -fsS -m 5 http://192.168.31.222:18500/agent/v1/health    # Гарчев, 1C-GARCHEV
curl -fsS -m 5 http://100.71.156.175:18500/agent/v1/health    # Малахов, 1C-MALAHOV (NetBird)
```

Из контейнера центра (проверяет маршрут из docker-сети наружу):

```bash
docker compose exec server curl -fsS -m 5 http://192.168.31.222:18500/agent/v1/health
docker compose exec server curl -fsS -m 5 http://100.71.156.175:18500/agent/v1/health
```

Затем в ЛК добавить агентов с адресами `http://192.168.31.222:18500` и `http://100.71.156.175:18500`
(старый адрес `http://10.20.1.42:18500` с этого сервера недоступен) и нажать «Проверить связь».
На виртуалках в `allowed-ips` агента должны быть `192.168.31.196` и `100.71.236.44`.

## 4. CI/CD (GitHub Actions)

При пуше в `release/pilot-2.3` workflow собирает образ и публикует `ghcr.io/viacheslav666/check_ofd:latest`
и `:sha-<короткий sha>`. Если заданы секреты сервера, затем по SSH выполняется
`docker compose pull && docker compose up -d` в `/opt/check-ofd` с `IMAGE_TAG=sha-<sha>` и проверяется `/api/health`.
Без секретов шаг деплоя пропускается, сборка образа не падает.

Секреты репозитория (Settings → Secrets and variables → Actions):

| Секрет | Значение |
|---|---|
| `SERVER_HOST` | адрес сервера, доступный **из интернета** (runner'ы GitHub не видят `192.168.31.196` и NetBird) |
| `SERVER_USER` | пользователь SSH, например `slava` (должен уметь запускать `docker compose`) |
| `SERVER_SSH_KEY` | приватный SSH-ключ для этого пользователя (целиком, с BEGIN/END) |
| `SERVER_DEPLOY_DIR` | `/opt/check-ofd` (если не задан — используется это значение) |
| `SERVER_PORT` | необязательно, порт SSH (по умолчанию 22) |
| `SERVER_KNOWN_HOSTS` | необязательно, строка known_hosts сервера; если нет — берётся через `ssh-keyscan` |

Важно: `192.168.31.196` — локальный адрес, runner GitHub до него не достучится. Варианты:
1. деплой вручную на сервере: `cd /opt/check-ofd && docker compose pull && docker compose up -d`;
2. self-hosted runner на самом сервере (тогда SSH не нужен);
3. публичный SSH-адрес/проброс порта — только если это допустимо по безопасности.

## 5. Обновление и откат

```bash
cd /opt/check-ofd
docker compose pull && docker compose up -d          # обновить до IMAGE_TAG из .env
sed -i 's|^IMAGE_TAG=.*|IMAGE_TAG=sha-<прошлый sha>|' .env && docker compose pull && docker compose up -d   # откат
```

Данные БД — в томе `check-ofd_ofd_pgdata`, файл ключа (если `CENTER_SECRETS_KEY` пуст) — в `check-ofd_server_secrets`.
`docker compose down` тома не удаляет; `docker compose down -v` — удаляет, не использовать.
