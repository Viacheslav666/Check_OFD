; Установщик агента ОФД для Windows Server 2019+ (Inno Setup 6).
; Сборка: scripts/build-agent-installer.sh (на Linux через wine) или ISCC.exe ofd-agent.iss на Windows.
; Папка payload\ рядом с этим файлом готовится скриптом сборки: ofd-agent.jar, ui\ofd-agent-ui.jar, jre\, WinSW-x64.exe,
; ofd-agent.xml, *.ps1.
;
; Тихая установка (параметры необязательны, кроме ключа при первой установке):
;   OFD-Agent-Setup.exe /VERYSILENT /SUPPRESSMSGBOXES /APIKEY=<ключ> /INN=635001808204 /ALLOWEDIPS=192.168.31.196 /PORT=18500 /NAME="РДП Самара" [/TRAYALL=1] [/DIR=C:\OFD-Agent]
;   Ключ лучше передать через переменную окружения OFD_AGENT_API_KEY (не видна в списке процессов), а /APIKEY не указывать.
;   Удаление без вопросов: unins000.exe /VERYSILENT [/REMOVEDATA=1]  (без /REMOVEDATA agent.yml и data сохраняются)

#ifndef AppVersion
  #define AppVersion "2.2.0"
#endif

[Setup]
AppId={{8C5D4F7E-0F0D-4C1B-9B5E-2C7A1F0D9A11}
AppName=Агент ОФД (Check_OFD)
AppVersion={#AppVersion}
AppVerName=Агент ОФД {#AppVersion}
AppPublisher=Check_OFD
VersionInfoVersion={#AppVersion}
VersionInfoDescription=Установщик агента ОФД (сбор чеков для Check_OFD)
DefaultDirName=C:\OFD-Agent
DisableProgramGroupPage=yes
DisableWelcomePage=no
WizardSmallImageFile=wizard-small.bmp
WizardImageFile=wizard-large.bmp
DisableDirPage=no
UsePreviousAppDir=yes
PrivilegesRequired=admin
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
OutputDir=output
OutputBaseFilename=OFD-Agent-Setup-{#AppVersion}
SetupIconFile=ofd-agent.ico
UninstallDisplayIcon={app}\ui\ofd-agent.ico
UninstallDisplayName=Агент ОФД (Check_OFD)
WizardStyle=modern
WizardSizePercent=110
Compression=lzma2/max
SolidCompression=yes
CloseApplications=no
SetupLogging=yes
UsedUserAreasWarning=no

[Languages]
Name: "ru"; MessagesFile: "compiler:Languages\Russian.isl"

[Messages]
ru.WelcomeLabel2=Будет установлен [name/ver].%n%nАгент забирает чеки из ОФД.ру по ключу API этого клиента и отдаёт их центральному серверу Check_OFD. Работает как служба Windows, значок в трее показывает состояние.%n%nПонадобится ключ API из личного кабинета lk.ofd.ru.
ru.FinishedHeadingLabel=Агент ОФД установлен

[Tasks]
Name: "trayall"; Description: "Показывать значок в трее всем пользователям этого сервера (иначе — только вам)"; Flags: unchecked
Name: "desktopreg"; Description: "Сохранить файл регистрации агента на Рабочий стол"

[Files]
Source: "payload\ofd-agent.jar"; DestDir: "{app}"; Flags: ignoreversion
Source: "payload\WinSW-x64.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "payload\ofd-agent.xml"; DestDir: "{app}"; Flags: ignoreversion
Source: "payload\*.ps1"; DestDir: "{app}"; Flags: ignoreversion
Source: "payload\agent.yml.example"; DestDir: "{app}"; Flags: ignoreversion
Source: "payload\README.txt"; DestDir: "{app}"; Flags: ignoreversion
Source: "payload\ui\*"; DestDir: "{app}\ui"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "payload\jre\*"; DestDir: "{app}\jre"; Flags: ignoreversion recursesubdirs createallsubdirs
; Для кнопки «Проверить» до установки: те же файлы во временной папке (в архиве хранятся один раз)
Source: "payload\ui\ofd-agent-ui.jar"; DestDir: "{tmp}\chk"; Flags: dontcopy
Source: "payload\jre\*"; DestDir: "{tmp}\chk\jre"; Flags: dontcopy recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Агент ОФД\Настройки агента ОФД"; Filename: "{app}\jre\bin\javaw.exe"; Parameters: "-jar ""{app}\ui\ofd-agent-ui.jar"" settings"; WorkingDir: "{app}\ui"; IconFilename: "{app}\ui\ofd-agent.ico"; Comment: "Ключ ОФД, юрлица, IP центра, интервал сбора"
Name: "{autoprograms}\Агент ОФД\Значок агента ОФД в трее"; Filename: "{app}\jre\bin\javaw.exe"; Parameters: "-jar ""{app}\ui\ofd-agent-ui.jar"" tray"; WorkingDir: "{app}\ui"; IconFilename: "{app}\ui\ofd-agent.ico"
Name: "{autoprograms}\Агент ОФД\Удалить агента ОФД"; Filename: "{uninstallexe}"

[Registry]
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "OFD Agent Tray"; ValueData: """{app}\jre\bin\javaw.exe"" -jar ""{app}\ui\ofd-agent-ui.jar"" tray"; Flags: uninsdeletevalue; Tasks: not trayall
Root: HKLM; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "OFD Agent Tray"; ValueData: """{app}\jre\bin\javaw.exe"" -jar ""{app}\ui\ofd-agent-ui.jar"" tray"; Flags: uninsdeletevalue; Tasks: trayall

[Run]
Filename: "{app}\jre\bin\javaw.exe"; Parameters: "-jar ""{app}\ui\ofd-agent-ui.jar"" tray"; WorkingDir: "{app}\ui"; Description: "Запустить значок агента в трее"; Flags: postinstall nowait skipifsilent runasoriginaluser
Filename: "{app}\jre\bin\javaw.exe"; Parameters: "-jar ""{app}\ui\ofd-agent-ui.jar"" settings --no-elevate"; WorkingDir: "{app}\ui"; Description: "Открыть настройки агента"; Flags: postinstall nowait skipifsilent unchecked

[UninstallRun]
Filename: "powershell.exe"; Parameters: "-NoProfile -ExecutionPolicy Bypass -File ""{app}\Uninstall-Agent.ps1"" -InstallDir ""{app}"""; Flags: runhidden waituntilterminated; RunOnceId: "UninstallOfdAgent"

[Code]
const
  DefaultCentralIp = '192.168.31.196';
  LkUrl = 'https://lk.ofd.ru';

var
  KeyPage: TWizardPage;
  KeyEdit: TPasswordEdit;
  KeyPlain: TNewEdit;
  ShowKey: TNewCheckBox;
  InnEdit: TNewEdit;
  CheckBtn: TNewButton;
  ResultMemo: TNewMemo;
  KeyHint, UpgradeHint: TNewStaticText;
  ServerPage: TInputQueryWizardPage;
  CheckedOk: Boolean;
  CheckedKey: String;
  FoundInns: String;
  FoundNames: String;
  InstallLog: String;
  ServiceOk: Boolean;

function SetEnvironmentVariable(lpName: String; lpValue: String): BOOL;
  external 'SetEnvironmentVariableW@kernel32.dll stdcall';

{ Строка в одинарных кавычках PowerShell }
function PsQ(S: String): String;
begin
  StringChangeEx(S, #39, #39#39, True);
  StringChangeEx(S, '"', '', True);
  Result := #39 + S + #39;
end;

function ParamOr(Name, Def: String): String;
begin
  Result := ExpandConstant('{param:' + Name + '|}');
  if Result = '' then Result := Def;
end;


function ExistingInstall: Boolean;
begin
  Result := FileExists(ExpandConstant('{app}\agent.yml'));
end;

function CurrentKey: String;
begin
  if ShowKey.Checked then Result := Trim(KeyPlain.Text) else Result := Trim(KeyEdit.Text);
end;

procedure ShowKeyClick(Sender: TObject);
begin
  if ShowKey.Checked then begin
    KeyPlain.Text := KeyEdit.Text;
    KeyPlain.Visible := True;
    KeyEdit.Visible := False;
  end else begin
    KeyEdit.Text := KeyPlain.Text;
    KeyEdit.Visible := True;
    KeyPlain.Visible := False;
  end;
end;

procedure KeyChanged(Sender: TObject);
begin
  CheckedOk := False;
end;

procedure OpenLk(Sender: TObject);
var
  Code: Integer;
begin
  ShellExec('open', LkUrl, '', '', SW_SHOWNORMAL, ewNoWait, Code);
end;

{ Разбор файла проверки: ok=1, error=..., org=ИНН<TAB>Название<TAB>Касс }
function ParseCheck(FileName: String; var ErrorText: String): Boolean;
var
  Lines: TArrayOfString;
  I, P1, P2: Integer;
  L, Inn, Name, Kkt, Rest, Shown: String;
begin
  Result := False;
  ErrorText := 'Проверка не выполнилась (нет результата).';
  FoundInns := '';
  FoundNames := '';
  Shown := '';
  if not LoadStringsFromFile(FileName, Lines) then Exit;
  for I := 0 to GetArrayLength(Lines) - 1 do begin
    L := Lines[I];
    if (I = 0) and (Length(L) > 0) and (Ord(L[1]) = $FEFF) then Delete(L, 1, 1);
    if L = 'ok=1' then Result := True
    else if Pos('error=', L) = 1 then ErrorText := Copy(L, 7, Length(L))
    else if Pos('org=', L) = 1 then begin
      Rest := Copy(L, 5, Length(L));
      P1 := Pos(#9, Rest);
      Inn := Copy(Rest, 1, P1 - 1);
      Rest := Copy(Rest, P1 + 1, Length(Rest));
      P2 := Pos(#9, Rest);
      Name := Copy(Rest, 1, P2 - 1);
      Kkt := Copy(Rest, P2 + 1, Length(Rest));
      if FoundInns <> '' then FoundInns := FoundInns + ',';
      FoundInns := FoundInns + Inn;
      if Name = '' then Name := 'ИНН ' + Inn + ' (название появится после первого сбора)';
      if FoundNames <> '' then FoundNames := FoundNames + ', ';
      FoundNames := FoundNames + Name;
      Shown := Shown + '   • ' + Name + '   (касс: ' + Kkt + ')' + #13#10;
    end;
  end;
  if Result then
    ResultMemo.Text := 'Ключ работает. Агент будет собирать чеки юрлиц:' + #13#10 + Shown
  else
    ResultMemo.Text := 'Ошибка: ' + ErrorText;
end;

function RunCheck(Silent: Boolean): Boolean;
var
  Java, Jar, OutFile, Params, Err: String;
  Code: Integer;
begin
  Result := False;
  if CurrentKey = '' then begin
    if not Silent then MsgBox('Вставьте ключ API ОФД.', mbError, MB_OK);
    Exit;
  end;
  ResultMemo.Text := 'Проверяю ключ в ОФД… Это займёт до минуты.';
  CheckBtn.Enabled := False;
  WizardForm.NextButton.Enabled := False;
  try
    ExtractTemporaryFiles('{tmp}\chk\*');
    Java := ExpandConstant('{tmp}\chk\jre\bin\java.exe');
    Jar := ExpandConstant('{tmp}\chk\ofd-agent-ui.jar');
    OutFile := ExpandConstant('{tmp}\check.txt');
    DeleteFile(OutFile);
    Params := '-jar "' + Jar + '" check --out "' + OutFile + '"';
    if Trim(InnEdit.Text) <> '' then Params := Params + ' --inn "' + Trim(InnEdit.Text) + '"';
    { /OFDBASEURL=... — только для проверки на тестовом стенде }
    if ExpandConstant('{param:OFDBASEURL|}') <> '' then
      Params := Params + ' --base-url "' + ExpandConstant('{param:OFDBASEURL|}') + '"';
    SetEnvironmentVariable('OFD_CHECK_KEY', CurrentKey);
    Exec(Java, Params, ExpandConstant('{tmp}'), SW_HIDE, ewWaitUntilTerminated, Code);
    SetEnvironmentVariable('OFD_CHECK_KEY', '');
    Result := ParseCheck(OutFile, Err);
    CheckedOk := Result;
    if Result then CheckedKey := CurrentKey;
  finally
    CheckBtn.Enabled := True;
    WizardForm.NextButton.Enabled := True;
  end;
end;

procedure CheckClick(Sender: TObject);
begin
  RunCheck(False);
end;

procedure CreateKeyPage;
var
  Lbl, InnLbl, Link: TNewStaticText;
begin
  KeyPage := CreateCustomPage(wpSelectDir, 'Ключ API ОФД',
    'Ключ нужен, чтобы агент забирал чеки из ОФД.ру. Он хранится только на этом сервере и никуда не передаётся.');

  Lbl := TNewStaticText.Create(KeyPage);
  Lbl.Parent := KeyPage.Surface;
  Lbl.Caption := 'Ключ API ОФД:';
  Lbl.Top := ScaleY(4);

  KeyEdit := TPasswordEdit.Create(KeyPage);
  KeyEdit.Parent := KeyPage.Surface;
  KeyEdit.Top := Lbl.Top + Lbl.Height + ScaleY(4);
  KeyEdit.Width := KeyPage.SurfaceWidth - ScaleX(110);
  KeyEdit.OnChange := @KeyChanged;

  KeyPlain := TNewEdit.Create(KeyPage);
  KeyPlain.Parent := KeyPage.Surface;
  KeyPlain.Top := KeyEdit.Top;
  KeyPlain.Width := KeyEdit.Width;
  KeyPlain.Visible := False;
  KeyPlain.OnChange := @KeyChanged;

  ShowKey := TNewCheckBox.Create(KeyPage);
  ShowKey.Parent := KeyPage.Surface;
  ShowKey.Caption := 'Показать';
  ShowKey.Left := KeyEdit.Width + ScaleX(12);
  ShowKey.Top := KeyEdit.Top + ScaleY(2);
  ShowKey.Width := ScaleX(95);
  ShowKey.OnClick := @ShowKeyClick;

  KeyHint := TNewStaticText.Create(KeyPage);
  KeyHint.Parent := KeyPage.Surface;
  KeyHint.AutoSize := False;
  KeyHint.WordWrap := True;
  KeyHint.Width := KeyPage.SurfaceWidth;
  KeyHint.Height := ScaleY(44);
  KeyHint.Top := KeyEdit.Top + KeyEdit.Height + ScaleY(6);
  KeyHint.Caption := 'Где взять: войдите в личный кабинет lk.ofd.ru, откройте «Настройки» — «Управление передачей данных» ' +
    '(раздел «API / интеграция») и скопируйте ключ API и вставьте сюда.';

  Link := TNewStaticText.Create(KeyPage);
  Link.Parent := KeyPage.Surface;
  Link.Caption := 'Открыть lk.ofd.ru';
  Link.Cursor := crHand;
  Link.Font.Color := clBlue;
  Link.Font.Style := [fsUnderline];
  Link.Top := KeyHint.Top + KeyHint.Height + ScaleY(2);
  Link.OnClick := @OpenLk;

  InnLbl := TNewStaticText.Create(KeyPage);
  InnLbl.Parent := KeyPage.Surface;
  InnLbl.Caption := 'ИНН (необязательно — юрлица найдутся по ключу):';
  InnLbl.Top := Link.Top + Link.Height + ScaleY(10);

  InnEdit := TNewEdit.Create(KeyPage);
  InnEdit.Parent := KeyPage.Surface;
  InnEdit.Top := InnLbl.Top + InnLbl.Height + ScaleY(4);
  InnEdit.Width := ScaleX(220);
  InnEdit.OnChange := @KeyChanged;

  CheckBtn := TNewButton.Create(KeyPage);
  CheckBtn.Parent := KeyPage.Surface;
  CheckBtn.Caption := 'Проверить';
  CheckBtn.Left := InnEdit.Left + InnEdit.Width + ScaleX(12);
  CheckBtn.Top := InnEdit.Top - ScaleY(1);
  CheckBtn.Width := ScaleX(120);
  CheckBtn.Height := InnEdit.Height + ScaleY(2);
  CheckBtn.OnClick := @CheckClick;

  ResultMemo := TNewMemo.Create(KeyPage);
  ResultMemo.Parent := KeyPage.Surface;
  ResultMemo.Top := InnEdit.Top + InnEdit.Height + ScaleY(10);
  ResultMemo.Width := KeyPage.SurfaceWidth;
  ResultMemo.Height := KeyPage.SurfaceHeight - ResultMemo.Top - ScaleY(22);
  ResultMemo.ReadOnly := True;
  ResultMemo.ScrollBars := ssVertical;
  ResultMemo.Text := 'Нажмите «Проверить»: установщик спросит у ОФД, подходит ли ключ, и покажет названия юрлиц.';

  UpgradeHint := TNewStaticText.Create(KeyPage);
  UpgradeHint.Parent := KeyPage.Surface;
  UpgradeHint.Top := KeyPage.SurfaceHeight - ScaleY(18);
  UpgradeHint.Font.Color := clGreen;
  UpgradeHint.Caption := 'Агент уже установлен: оставьте поле пустым, чтобы сохранить прежний ключ и токен.';
  UpgradeHint.Visible := False;
end;

procedure CreateServerPage;
begin
  ServerPage := CreateInputQueryPage(KeyPage.ID, 'Центральный сервер',
    'Куда агент будет отдавать чеки',
    'Агент отвечает только центральному серверу Check_OFD (ESM Monitor) — с указанных IP. ' +
    'Порт будет открыт в брандмауэре только для них. Имя агента — так его увидят в списке агентов центра.');
  ServerPage.Add('IP центрального сервера (несколько — через запятую, можно подсеть 10.10.50.0/24):', False);
  ServerPage.Add('Порт агента:', False);
  ServerPage.Add('Имя агента:', False);
  ServerPage.Values[0] := ParamOr('ALLOWEDIPS', DefaultCentralIp);
  ServerPage.Values[1] := ParamOr('PORT', '18500');
  ServerPage.Values[2] := ParamOr('NAME', GetComputerNameString);
end;

procedure InitializeWizard;
begin
  CreateKeyPage;
  CreateServerPage;
  KeyEdit.Text := ExpandConstant('{param:APIKEY|}');
  InnEdit.Text := ExpandConstant('{param:INN|}');
end;

function DesktopCopyNote: String;
begin
  if WizardIsTaskSelected('desktopreg') then Result := '(и копия на Рабочем столе). ' else Result := '';
end;

procedure CurPageChanged(CurPageID: Integer);
var
  RunVisible: Boolean;
begin
  if CurPageID = KeyPage.ID then begin
    UpgradeHint.Visible := ExistingInstall;
    WizardForm.ActiveControl := KeyEdit;
  end;
  if CurPageID = wpFinished then begin
    if ServiceOk then
      WizardForm.FinishedLabel.Caption :=
        'Служба «ofd-agent» запущена, значок агента появится в трее.' + #13#10#13#10 +
        'Файл регистрации для центра: ' + ExpandConstant('{app}\agent-registration.json') + #13#10 +
        DesktopCopyNote + 'Передайте его администратору центра: «Агенты» — «Добавить агента из файла». ' +
        'В файле есть токен агента, ключа ОФД в нём нет.'
    else
      WizardForm.FinishedLabel.Caption :=
        'Файлы агента скопированы, но служба не настроена.' + #13#10 +
        'Журнал: ' + ExpandConstant('{app}\install-agent.log') + #13#10 +
        'Исправьте причину и запустите установку ещё раз (настройки сохранятся).';
    WizardForm.FinishedLabel.AdjustHeight;
    { список галочек — под текстом; скрыть на время сдвига, иначе остаётся след старой отрисовки }
    RunVisible := WizardForm.RunList.Visible;
    WizardForm.RunList.Visible := False;
    WizardForm.RunList.Top := WizardForm.FinishedLabel.Top + WizardForm.FinishedLabel.Height + ScaleY(12);
    WizardForm.RunList.Visible := RunVisible;
    WizardForm.RunList.Invalidate;
  end;
end;

function ValidIpList(S: String): Boolean;
var
  I: Integer;
  C: Char;
begin
  Result := Trim(S) <> '';
  for I := 1 to Length(S) do begin
    C := S[I];
    if not (((C >= '0') and (C <= '9')) or ((C >= 'a') and (C <= 'f')) or ((C >= 'A') and (C <= 'F')) or
            (C = '.') or (C = ':') or (C = '/') or (C = ',') or (C = ' ') or (C = ';')) then Result := False;
  end;
end;

function NextButtonClick(CurPageID: Integer): Boolean;
var
  P: Integer;
begin
  Result := True;
  if CurPageID = KeyPage.ID then begin
    if (CurrentKey = '') and ExistingInstall then Exit;
    if CurrentKey = '' then begin
      MsgBox('Вставьте ключ API ОФД (подсказка — под полем ввода).', mbError, MB_OK);
      Result := False;
      Exit;
    end;
    if not (CheckedOk and (CheckedKey = CurrentKey)) then RunCheck(True);
    if not CheckedOk then begin
      if Trim(InnEdit.Text) = '' then begin
        MsgBox('Ключ не прошёл проверку. Исправьте ключ или, если на этом сервере нет доступа к ОФД прямо сейчас, ' +
               'укажите ИНН вручную и продолжите.', mbError, MB_OK);
        Result := False;
      end else
        Result := MsgBox('Ключ не прошёл проверку:' + #13#10 + ResultMemo.Text + #13#10#13#10 +
                         'Продолжить установку без проверки?', mbConfirmation, MB_YESNO) = IDYES;
    end;
  end else if CurPageID = ServerPage.ID then begin
    if not ValidIpList(ServerPage.Values[0]) then begin
      MsgBox('Укажите IP центрального сервера, например ' + DefaultCentralIp + '.', mbError, MB_OK);
      Result := False;
      Exit;
    end;
    P := StrToIntDef(Trim(ServerPage.Values[1]), 0);
    if (P < 1) or (P > 65535) then begin
      MsgBox('Порт должен быть числом от 1 до 65535 (обычно 18500).', mbError, MB_OK);
      Result := False;
      Exit;
    end;
    if Trim(ServerPage.Values[2]) = '' then ServerPage.Values[2] := GetComputerNameString;
  end;
end;

function UpdateReadyMemo(Space, NewLine, MemoUserInfoInfo, MemoDirInfo, MemoTypeInfo, MemoComponentsInfo,
  MemoGroupInfo, MemoTasksInfo: String): String;
var
  K: String;
begin
  if CurrentKey = '' then K := 'прежний (из agent.yml)' else K := 'задан (скрыт)';
  Result := MemoDirInfo + NewLine + NewLine +
    'Ключ API ОФД:' + NewLine + Space + K + NewLine;
  if FoundNames <> '' then
    Result := Result + 'Юрлица:' + NewLine + Space + FoundNames + NewLine;
  Result := Result +
    'Центральный сервер (белый список IP):' + NewLine + Space + ServerPage.Values[0] + NewLine +
    'Порт агента:' + NewLine + Space + ServerPage.Values[1] + NewLine +
    'Имя агента:' + NewLine + Space + ServerPage.Values[2] + NewLine + NewLine + MemoTasksInfo;
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  Result := '';
  { обновление: остановить службу и значок, чтобы заменить файлы }
  Exec(ExpandConstant('{sys}\sc.exe'), 'stop ofd-agent', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Exec('powershell.exe', '-NoProfile -Command "Get-Process javaw,java -ErrorAction SilentlyContinue | ' +
       'Where-Object { $_.Path -like ''' + ExpandConstant('{app}') + '\*'' } | Stop-Process -Force; ' +
       '$s = Get-Service ofd-agent -ErrorAction SilentlyContinue; if ($s) { $s.WaitForStatus(''Stopped'', ''00:01:00'') }"',
       '', SW_HIDE, ewWaitUntilTerminated, Code);
end;

procedure RunInstallScript;
var
  Params, Inns, Ips, Name, Port, Reg, LogFile, Key: String;
  Code: Integer;
  Lines: TArrayOfString;
  I: Integer;
  Tail: String;
begin
  if WizardSilent then begin
    Key := ExpandConstant('{param:APIKEY|}');
    Inns := ExpandConstant('{param:INN|}');
    Ips := ParamOr('ALLOWEDIPS', DefaultCentralIp);
    Port := ParamOr('PORT', '18500');
    Name := ParamOr('NAME', GetComputerNameString);
  end else begin
    Key := CurrentKey;
    Inns := FoundInns;
    if Inns = '' then Inns := Trim(InnEdit.Text);
    Ips := ServerPage.Values[0];
    Port := Trim(ServerPage.Values[1]);
    Name := Trim(ServerPage.Values[2]);
  end;
  StringChangeEx(Ips, ' ', '', True);
  StringChangeEx(Ips, ';', ',', True);
  Reg := '';
  if WizardIsTaskSelected('desktopreg') then Reg := ExpandConstant('{userdesktop}\agent-registration.json');
  LogFile := ExpandConstant('{app}\install-agent.log');
  Params := '& ' + PsQ(ExpandConstant('{app}\Install-Agent.ps1')) +
    ' -InstallDir ' + PsQ(ExpandConstant('{app}')) + ' -AllowedIps ' + PsQ(Ips) +
    ' -Port ' + IntToStr(StrToIntDef(Port, 18500)) + ' -Name ' + PsQ(Name);
  if Inns <> '' then Params := Params + ' -Inn ' + PsQ(Inns);
  if FileExists(ExpandConstant('{tmp}\check.txt')) then
    Params := Params + ' -OrgNamesFile ' + PsQ(ExpandConstant('{tmp}\check.txt'));
  if Reg <> '' then Params := Params + ' -RegistrationOut ' + PsQ(Reg);
  if WizardIsTaskSelected('trayall') or (ExpandConstant('{param:TRAYALL|0}') <> '0') then Params := Params + ' -TrayForAllUsers';
  Params := '-NoProfile -NonInteractive -ExecutionPolicy Bypass -Command "try { ' + Params + ' *> ' + PsQ(LogFile) +
    '; exit 0 } catch { $_ | Out-File -Append -Encoding utf8 ' + PsQ(LogFile) + '; exit 1 }"';
  if Key <> '' then SetEnvironmentVariable('OFD_AGENT_API_KEY', Key);
  WizardForm.StatusLabel.Caption := 'Регистрирую службу ofd-agent, брандмауэр и файл регистрации…';
  Exec('powershell.exe', Params, ExpandConstant('{app}'), SW_HIDE, ewWaitUntilTerminated, Code);
  SetEnvironmentVariable('OFD_AGENT_API_KEY', '');
  InstallLog := LogFile;
  ServiceOk := (Code = 0) and FileExists(ExpandConstant('{app}\ofd-agent.exe'));
  if not ServiceOk then begin
    Tail := '';
    if LoadStringsFromFile(LogFile, Lines) then
      for I := GetArrayLength(Lines) - 12 to GetArrayLength(Lines) - 1 do
        if I >= 0 then Tail := Tail + Lines[I] + #13#10;
    SuppressibleMsgBox('Служба агента не настроена (код ' + IntToStr(Code) + ').' + #13#10 +
      'Журнал: ' + LogFile + #13#10#13#10 + Tail, mbError, MB_OK, IDOK);
  end;
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if CurStep = ssPostInstall then RunInstallScript;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var
  Dir: String;
begin
  if CurUninstallStep = usPostUninstall then begin
    Dir := ExpandConstant('{app}');
    if DirExists(Dir) then begin
      if (not UninstallSilent and (MsgBox('Удалить также настройки агента (agent.yml с ключом ОФД и токеном), ' +
          'файл регистрации и локальную базу чеков?' + #13#10 + 'Если собираетесь переустановить агента — нажмите «Нет».',
          mbConfirmation, MB_YESNO or MB_DEFBUTTON2) = IDYES)) or
         (UninstallSilent and (ExpandConstant('{param:REMOVEDATA|0}') <> '0')) then
        DelTree(Dir, True, True, True);
    end;
  end;
end;
