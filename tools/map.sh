#!/bin/sh
# Peta kode ringkas (selalu fresh, nomor baris akurat). Jalankan: sh tools/map.sh
# Lalu baca hanya potongan yang perlu: sed -n 'MULAI,SELESAIp' <file>
D=app/src/main/java/com/superlufi/supergit
for f in $D/*.kt; do
  echo "## $(basename $f) ($(wc -l < $f) baris)"
  grep -nE '^\s*(private |internal |override )*(suspend )?(fun|class|object|enum class|data class|sealed class|const val) |\[UI:|\[STATE\]' "$f" \
    | sed 's/{.*$//' | cut -c1-110
done
