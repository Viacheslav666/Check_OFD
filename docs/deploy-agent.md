# Развёртывание агента на RDP клиента

## Требования

| | |
|---|---|
| ОС | Windows Server 2019 Standard x64 (основная; подойдут 2016/2022, Windows 10/11 x64), права администратора |
| ПО | ничего: Java 21 (Temurin/jlink) и WinSW входят в `ofd-agent-windows.zip`; Docker не нужен |
| Ресурсы | ~150–300 МБ RAM, < 0,5 ядра при сборе; диск: ~250 МБ программа + 100–400 МБ база за 90 дней |
| Сеть | постоянный IP RDP; исходящий HTTPS к `ofd.ru`; входящий TCP 18500 **только с IP центра** (сейчас `192.168.31.196`) |
| Ключ ОФД | свой у каждого клиента (один ключ = один агент), хранится только в `agent.yml` |

## Где скачать архив

Готовый `ofd-agent-windows.zip` собирает workflow [Agent Windows](https://github.com/Viacheslav666/Check_OFD/actions/workflows/agent-windows.yml):

1. Откройте последний зелёный запуск на ветке `feature/agents` (или на pull request в неё).
2. Внизу страницы запуска — артефакт **ofd-agent-windows** (~73 МБ, хранится 14 дней). GitHub отдаёт его своим zip: внутри лежит `ofd-agent-windows.zip`, его и распаковывайте на сервер.
3. По тегу `v*` (например `v2.1.0`) тот же архив публикуется в [Releases](https://github.com/Viacheslav666/Check_OFD/releases). Тег в репозиторий ещё не ставился: пока архив только артефакт Actions.

В архиве нет ключей ОФД, токенов и паролей. Состав: `ofd-agent.jar`, `jre\` (Java 21), `WinSW-x64.exe`, `ofd-agent.xml`, `Install-Agent.ps1`, `Update-Agent.ps1`, `Set-AgentAllowedIps.ps1`, `Uninstall-Agent.ps1`, `AgentCommon.ps1`, `agent.yml.example`, `README.txt`.

## Установка на Windows Server 2019

PowerShell от администратора. Java ставить не нужно.

1. Скачайте `ofd-agent-windows.zip` (шаги выше) и распакуйте, например в `C:\Temp\ofd-agent`.
2. Впишите ключ ОФД и ИНН при запуске установщика. Ключ берётся в личном кабинете ОФД и вводится скрытым запросом, в историю команд он не попадает. Для пилота Яковлева ИНН `631227730400`.
3. Укажите IP центра в `-AllowedIps` (по умолчанию `192.168.31.196`). Несколько адресов — через запятую, можно CIDR. С других адресов агент отвечает `403`.
4. Установите службу:

```powershell
Set-ExecutionPolicy -Scope Process Bypass -Force
.\Install-Agent.ps1 -Inn 631227730400 -Name "ИП Яковлев" -AllowedIps 192.168.31.196
```

Установщик копирует файлы в `C:\OFD-Agent`, пишет `agent.yml`, регистрирует службу `ofd-agent` (WinSW, автозапуск, перезапуск при сбое) и создаёт правило брандмауэра. В конце печатает имя, IP, порт и токен агента — его нужно вписать в карточку агента в центре. Токен в этот документ и в git не копируйте.

5. Проверьте здоровье с машины центра:

```powershell
curl http://<IP агента>:18500/agent/v1/health
```

Ответ: `{"status":"UP"…}`. Запрос `/agent/v1/status` без токена — `401`. С адреса вне белого списка — `403`.

6. Порт в брандмауэре. Установщик уже создаёт входящее правило «OFD Agent 18500» (группа «OFD Agent»): TCP 18500 только с адресов `-AllowedIps`. Проверка:

```powershell
Get-NetFirewallRule -DisplayName "OFD Agent 18500" | Get-NetFirewallAddressFilter
```

Если правило удалили вручную, откройте порт снова только для центра:

```powershell
New-NetFirewallRule -DisplayName "OFD Agent 18500" -Direction Inbound -Action Allow -Protocol TCP -LocalPort 18500 -RemoteAddress 192.168.31.196
```

Смена адреса центра без переустановки: `C:\OFD-Agent\Set-AgentAllowedIps.ps1 -AllowedIps <новый IP>`.

Что делает установщик:
1. Проверяет права администратора, ИНН (10/12 цифр), адреса белого списка (IPv4/IPv6/CIDR).
2. Копирует агента, Java и служебные скрипты в `C:\OFD-Agent`.
3. Пишет `agent.yml` (UTF-8): ключ ОФД, ИНН, сгенерированный токен (64 hex), `allowed-ips`. Если `agent.yml`
   уже есть — не перезаписывает его (только белый список), для перезаписи — `-Force`.
4. Оставляет права на папку только Администраторам и SYSTEM (`icacls`, SID — работает на русской Windows).
5. Регистрирует и запускает службу `ofd-agent` (WinSW: автозапуск с задержкой, перезапуск при сбое).
6. Создаёт правило брандмауэра «OFD Agent 18500» (группа «OFD Agent»): вход TCP 18500 только с адресов белого списка.
7. Ждёт, пока агент начнёт слушать порт, и выводит имя, IP, порт и токен для ЛК центра.

Файлы: `C:\OFD-Agent\agent.yml` (секреты), `C:\OFD-Agent\data\agent.mv.db` (H2), `C:\OFD-Agent\data\ofd-agent.log`.
Служба: `Get-Service ofd-agent`, `Restart-Service ofd-agent` (или `C:\OFD-Agent\ofd-agent.exe status|restart`).

## Смена IP центра (белый список) — без переустановки

```powershell
C:\OFD-Agent\Set-AgentAllowedIps.ps1 -AllowedIps 192.168.31.200
C:\OFD-Agent\Set-AgentAllowedIps.ps1 -Show
```

- Меняет `agent.allowed-ips` в `agent.yml` и правило брандмауэра; служба не перезапускается.
- Агент проверяет дату изменения `agent.yml` раз в `agent.allowlist-reload-seconds` (10 с) и применяет новый список;
  в логе: «Белый список IP обновлён из agent.yml: [...] -> [...]».
- Пустой, ошибочный (`192.168.31.999`, имя хоста) или невалидный YAML не применяются — действует прежний список, в логе ошибка.
- При ручной правке `agent.yml` не забудьте правило брандмауэра (или запустите скрипт — он сделает оба шага).
- Ключ ОФД (раз в год), токен и порт: правка `agent.yml` → `Restart-Service ofd-agent`.

## Обновление / удаление

- `.\Update-Agent.ps1` из папки нового архива: резервная копия в `C:\OFD-Agent\backup\<дата>`, замена `ofd-agent.jar` и `jre`,
  запуск; `agent.yml` и `data` сохраняются; если новая версия не поднялась за 90 с — откат.
- `C:\OFD-Agent\Uninstall-Agent.ps1` — служба и правила брандмауэра; `-RemoveData` — удалить и папку (ключ, база).

## Сборка архива

- GitHub Actions [agent-windows.yml](../.github/workflows/agent-windows.yml): на pull request и push в `feature/agents` или `main` выкладывает артефакт `ofd-agent-windows`; на тег `v*` публикует GitHub Release с тем же zip. Ключей в сборке нет.
- Linux: `scripts/package-agent-windows.sh [каталог]` — Temurin JRE 21 для Windows x64 и WinSW, SHA256 проверяется.
- Windows + JDK 21: `scripts\windows\package-agent.ps1` (runtime через `jlink`, ~60 МБ; `-Runtime temurin` — готовый JRE).
- Workflow `release.yml` по-прежнему собирает десктоп и агент при push в `main`. Для пилота на `feature/agents` берите артефакт Agent Windows.

## Linux / Docker (не основной вариант)

```bash
docker build -f Dockerfile.agent -t ofd-agent .
docker run -d --name ofd-agent --restart unless-stopped -p 18500:18500 -v ofd-agent-data:/data \
  -e AGENT_NAME="РДП Самара" -e AGENT_TOKEN="<32+ символа>" -e AGENT_ALLOWED_IPS="192.168.31.196" \
  -e OFD_MODE=live -e OFD_API_KEY="<ключ>" -e OFD_INN=635001808204 ofd-agent
```

При пробросе порта Docker агент видит IP шлюза Docker, а не центра — указывайте подсеть Docker
(например `172.16.0.0/12`) **и** ограничьте порт брандмауэром хоста адресом центра, либо используйте `--network host`.

## Проверка

С машины центра: `curl http://<IP агента>:18500/agent/v1/health` → `{"status":"UP"…}`.
С чужого IP — `403`. Без токена `/agent/v1/status` — `401`.
## Хранение чеков в центре

Центр хранит чеки 90 дней по дате документа (`doc_date_time`). Раз в сутки (по умолчанию в 03:00) удаляются более старые чеки; позиции чека и расчёт тары уходят каскадом. Срок задаётся переменной `RECEIPT_RETENTION_DAYS` (0 — не чистить). Расписание — `RECEIPT_RETENTION_CRON`.