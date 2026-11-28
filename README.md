# Editor Independente — base Android (0.1.0)

Projeto novo e independente, criado sem copiar código, recursos, nomes internos ou arquivos de outros aplicativos. O app usa somente APIs nativas do Android para selecionar mídias.

## O que existe nesta etapa

- App Android nativo em Kotlin, interface em português do Brasil.
- Seletor de documentos do Android (SAF) para importar uma ou várias imagens e vídeos.
- Lista das mídias escolhidas com o nome fornecido pelo próprio documento/provedor.
- Pré-visualização de imagens e reprodução de vídeos com controles nativos.
- Acesso por URI concedida pelo seletor: não copia, renomeia, modifica nem apaga os originais. Quando o provedor permite, o app guarda a permissão de leitura para reutilizar o acesso.
- Sem permissões amplas de armazenamento, rede, chaves, serviços externos ou conexão com Toqi.

## Limites desta base

Isto ainda não é um editor de vídeo completo. Não há linha do tempo, corte/trim, montagem de clipes, áudio, texto, efeitos, exportação/renderização, salvamento de projetos, sincronização ou integração com Toqi. A lista selecionada existe apenas durante a execução atual do app; disponibilidade posterior das URIs depende do provedor de documentos e das permissões concedidas.

## Estrutura

- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`: configuração Gradle.
- `app/build.gradle.kts`: módulo Android.
- `app/src/main/AndroidManifest.xml`: manifesto, sem permissões de rede/armazenamento amplo.
- `app/src/main/java/br/com/mangaverse/editorindependente/MainActivity.kt`: tela, SAF e pré-visualização.
- `app/src/main/res/values/`: nome e tema.

## Compilar (build ainda não executado localmente)

A configuração usa Android Gradle Plugin 8.7.3, Kotlin Android Plugin 2.0.21, Gradle 8.9, JDK 17 e Android SDK Platform 35. O projeto não inclui Gradle Wrapper: em ambiente local, instale esses requisitos e execute `gradle --no-daemon :app:assembleDebug` na pasta do projeto.

O workflow `.github/workflows/android-debug.yml` configura JDK 17, Android SDK 35 e Gradle 8.9; executa `:app:assembleDebug` e publica `app/build/outputs/apk/debug/app-debug.apk` como artifact `editor-independente-debug-apk` por 14 dias. Ele roda em push, pull request e manualmente (`workflow_dispatch`). O workflow só executará após estes arquivos serem enviados a um repositório GitHub.

Neste ambiente não há Java nem Gradle instalados e há menos de 100 MB livres; por isso, nenhum APK/build foi produzido nem dependências foram instaladas.

## Próximos passos possíveis

1. Instalar/validar o ambiente Android e compilar em aparelho/emulador.
2. Acrescentar modelo simples de projeto e ordenação de clipes, mantendo originais intactos.
3. Projetar uma linha do tempo e operações de edição explicitamente definidas.
4. Só depois implementar exportação e avaliar separadamente eventual integração com Toqi.
