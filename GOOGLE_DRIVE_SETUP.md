# Configuração do Backup no Google Drive — Flight Logger

O Flight Logger já possui toda a integração com a API REST v3 do Google Drive e o fluxo OAuth 2.0 (`Identity.getAuthorizationClient`) implementados. Para que o botão **Enviar Drive / Restaurar** funcione na sua conta Google, faça uma única vez a configuração gratuita abaixo no **Google Cloud Console**:

## 1. Criar ou selecionar um projeto no Google Cloud
1. Acesse [https://console.cloud.google.com/](https://console.cloud.google.com/).
2. Clique no seletor de projeto no topo e crie um novo projeto (ex.: `Flight Logger`).

## 2. Habilitar a Google Drive API
1. No menu lateral, vá em **APIs e serviços → Biblioteca** (*Library*).
2. Pesquise por **Google Drive API**.
3. Clique em **Ativar** (*Enable*).

## 3. Configurar a Tela de Permissão OAuth (OAuth Consent Screen)
1. Vá em **Google Auth Platform → Visão geral / Público-alvo** (ou **APIs e serviços → Tela de permissão OAuth**).
2. Escolha **Externo** (*External*).
3. Preencha o nome do app (`Flight Logger`), e-mail de suporte e e-mail de contato.
4. Na etapa de **Escopos** (*Scopes*), adicione o escopo:
   - `https://www.googleapis.com/auth/drive.file` *(permite que o app acesse apenas os arquivos de backup criados pelo próprio app)*.
5. Em **Usuários de teste** (*Test users*), adicione o seu e-mail do Gmail (enquanto o app estiver em modo de teste, somente os e-mails listados poderão autorizar o login).

## 4. Gerar o SHA-1 do certificado Android do seu computador
No terminal (PowerShell) dentro da pasta do projeto, execute:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat signingReport
```

Copie o valor de **`SHA1`** da variante **`debug`** (algo como `A1:B2:C3:...`).
> **Dica:** Se no futuro você gerar um APK assinado de `release`, crie também um segundo cliente OAuth com o SHA-1 da sua keystore de release.

## 5. Criar o ID do cliente OAuth 2.0 para Android
1. No Google Cloud Console, vá em **APIs e serviços → Credenciais → Criar credenciais → ID do cliente OAuth**.
2. Em **Tipo de aplicativo**, selecione **Android**.
3. Preencha exatamente:
   - **Nome do pacote:** `com.flightlogger.app`
   - **Impressão digital do certificado SHA-1:** cole o SHA-1 copiado no passo 4.
4. Clique em **Criar**.
   *(Não é necessário colar nenhum Client ID ou Client Secret no código Android — o Google Play Services identifica o app automaticamente pelo par `packageName + SHA-1`.)*

## 6. Usar no aplicativo (Manual e Backup Automático Periódico)
1. Abra o **Flight Logger** → aba **Configurações**.
2. Em **Backup Automático Periódico**, escolha a frequência (**Diário**, **Semanal** ou **Mensal**), selecione os destinos (**Backup Local** e/ou **Google Drive**) e defina se o envio para o Drive pode usar **Somente Wi-Fi** ou **Wi-Fi e Dados Móveis**, depois toque em **Salvar Configurações**.
3. Na seção **Backup no Google Drive**, toque em **Enviar Drive**.
4. Na primeira vez, o Android abrirá a tela de consentimento da sua conta Google para aprovar o acesso aos arquivos do app. Depois dessa autorização inicial, os backups periódicos conseguem renovar o token silenciosamente em segundo plano.
5. **Arquivo único e proteção contra queda de conexão:** tanto o backup manual quanto o periódico enviam primeiro um arquivo temporário (`flight_logger_backup_staging_*.json`), validam tamanho e `md5Checksum` retornados pelo Google Drive, promovem para `flight_logger_backup_latest.json` e só então removem versões anteriores. Se a conexão cair no meio, o backup anterior permanece intacto.
6. O agendamento pula o envio automaticamente se não houver alterações nos voos/configurações desde o último backup bem-sucedido e envia notificação no Android apenas se ocorrer falha persistente ou necessidade de reautorização.
