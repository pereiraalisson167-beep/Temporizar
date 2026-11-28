#!/usr/bin/env bash
# Publica o APK gerado como um Release do GitHub (arquivo temporizar.apk).
set -euo pipefail

APK="$(ls app/build/outputs/apk/release/*.apk | head -n 1)"
VERSION="$(grep -oE 'versionName = "[^"]+"' app/build.gradle.kts | head -n 1 | cut -d'"' -f2)"
BUILD="${GITHUB_RUN_NUMBER}"
cp "$APK" temporizar.apk
ls -la temporizar.apk

if [ "${SIGNED:-false}" = "true" ]; then
  gh release create "v${VERSION}-${BUILD}" temporizar.apk \
    --target "${GITHUB_SHA}" \
    --title "Temporizar ${VERSION} (versão ${BUILD})" \
    --notes "Baixe o arquivo **temporizar.apk** abaixo e abra no celular para instalar ou atualizar. O histórico de sessões é mantido na atualização." \
    --latest
else
  gh release create "teste-${BUILD}" temporizar.apk \
    --target "${GITHUB_SHA}" \
    --title "TESTE ${VERSION} (${BUILD}) - assinatura temporária" \
    --notes "Versão apenas para teste. **Não instale no celular**: esta versão não aceita atualização por cima. Cadastre o segredo TEMPORIZADOR_KEY no repositório para gerar a versão definitiva." \
    --prerelease
fi
