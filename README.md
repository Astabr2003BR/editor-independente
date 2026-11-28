# Verse Studio — base Android (0.1.0)

Projeto novo e independente, criado sem copiar código, recursos, nomes internos ou arquivos de outros aplicativos. O app usa somente APIs nativas do Android para selecionar mídias.

## O que existe nesta etapa

- App Android nativo em Kotlin, interface em português do Brasil.
- Seletor de documentos do Android (SAF) para importar uma ou várias imagens e vídeos.
- Lista das mídias escolhidas com o nome fornecido pelo próprio documento/provedor.
- Pré-visualização de imagens e reprodução de vídeos com controles nativos.
- Acesso por URI concedida pelo seletor: não copia, renomeia, modifica nem apaga os originais. Quando o provedor permite, o app guarda a permissão de leitura para reutilizar o acesso.
- Sem permissões amplas de armazenamento, rede, chaves, serviços externos ou conexão com Toqi.

## Limites desta base

Isto ainda não é um editor completo. Há uma timeline simples, um fluxo de corte legado que permanece fechado por segurança, salvamento local do projeto e exportação experimental de sequência com Media3. Não há texto, efeitos, sincronização ou integração com Toqi. A exportação depende dos decodificadores/encoders e das permissões que o aparelho/provedor SAF disponibilizar; falhas do codec continuam possíveis.

## Estrutura

- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`: configuração Gradle.
- `app/build.gradle.kts`: módulo Android.
- `app/src/main/AndroidManifest.xml`: manifesto, sem permissões de rede/armazenamento amplo.
- `app/src/main/java/br/com/mangaverse/editorindependente/MainActivity.kt`: tela, SAF e pré-visualização.
- `app/src/main/res/values/`: nome e tema.

## Compilar e testar

O projeto usa Android Gradle Plugin 8.7.3, Kotlin Android Plugin 2.0.21, JDK 17, Android SDK Platform 36 e Gradle 8.11.1; não inclui Gradle Wrapper. Para compilar e rodar os testes JVM localmente: `gradle --no-daemon :app:testDebugUnitTest :app:assembleDebug`.

O teste de integração `Media3TimelineExporterInstrumentedTest` usa bytes reais de um MP4 H.264 de 1 s e gera um JPEG real no aparelho/emulador. Ele exporta vídeo + imagem, verifica trilha/amostras, duração e decodifica quadros coloridos de ambos os segmentos. Para executá-lo com um emulador já iniciado: `gradle --no-daemon :app:connectedDebugAndroidTest`.

O workflow `.github/workflows/android-debug.yml` roda os testes JVM, o teste de mídia em emulador Android 35 e a compilação do APK em push, pull request ou manualmente. O teste de integração não substitui validação física em aparelhos/SAF de fabricantes diferentes; codecs e provedores reais continuam variáveis.

## Próximos passos possíveis

1. Instalar/validar o ambiente Android e compilar em aparelho/emulador.
2. Acrescentar modelo simples de projeto e ordenação de clipes, mantendo originais intactos.
3. Projetar uma linha do tempo e operações de edição explicitamente definidas.
4. Só depois implementar exportação e avaliar separadamente eventual integração com Toqi.
