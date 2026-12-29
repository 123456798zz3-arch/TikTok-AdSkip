# sign.sh: функция sign ФАЙЛ [ИТОГ] подписывает APK ключом проекта. Ключ и пароль берутся из папки KEYS (env.sh), в проект не копируются.
set -a; . "$KEYS/.env"; set +a; export ADSKIP_KEYSTORE="$(cygpath -aw "$KEYS/adskip.jks")"
sign() {
  "$J/java" -cp "mod/out;$BT/lib/apksigner.jar" Sign sign --ks ADSKIP_KEYSTORE --ks-pass env:ADSKIP_KEY_PASSWORD --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false --min-sdk-version 28 --out "${2:-$1}" "$1" 2>&1 | grep -v "JDK_JAVA\|^WARNING" || true
}
export -f sign
