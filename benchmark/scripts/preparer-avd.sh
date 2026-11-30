#!/usr/bin/env bash
# Prépare l'émulateur pour les mesures du module :benchmark : le même jeu de
# morceaux à chaque séance, dans le MediaStore, prêt à lister.
#
#   benchmark/scripts/preparer-avd.sh <dossier de musique>
#   WAVEFLOW_BENCH_MUSIQUE=<dossier de musique> benchmark/scripts/preparer-avd.sh
#
# Aucun morceau n'est versionné : le script prend, dans le dossier donné, les
# 60 premiers fichiers .mp3 par ordre d'octets de leur nom (`LC_ALL=C sort`),
# sans descendre dans les sous-dossiers. Il imprime deux empreintes, à recopier
# avec les mesures :
# - celle du jeu, sur le nom et le contenu (MD5) de chaque fichier : tant que
#   le dossier ne change pas, elle ne change pas ;
# - celle de la bibliothèque, sur le chemin, la taille et les tags que lit
#   l'application (COLONNES_BIBLIOTHEQUE) de toute la musique que le
#   MediaStore de l'appareil connaît. L'application liste toute la
#   musique de l'appareil, pas seulement le jeu : une image d'AVD qui porte
#   déjà des morceaux les ajoute aux mesures, et cette empreinte le montre.
# Deux séances ne se comparent qu'avec les deux mêmes empreintes. Pour que le
# script s'arrête quand l'une d'elles diffère de celle de la ligne de départ :
#
#   WAVEFLOW_BENCH_JEU_ATTENDU=<empreinte du jeu> \
#   WAVEFLOW_BENCH_BIBLIOTHEQUE_ATTENDUE=<empreinte de la bibliothèque> \
#   benchmark/scripts/preparer-avd.sh <dossier de musique>
#
# Le jeu se vérifie avant de toucher l'appareil, la bibliothèque une fois le
# jeu scanné. Sans ces variables, le script imprime les empreintes sans juger.
#
# Les fichiers prennent sur l'appareil un nom neutre, bench-001.mp3 et
# suivants : l'application affiche les tags, pas le nom du fichier, et le shell
# de l'appareil n'a ainsi aucun nom accentué ni apostrophe à citer.
#
# Le script coupe aussi le Wi-Fi et les données de l'appareil (étape 6). Il le
# rappelle en finissant, avec la commande qui les rétablit.
#
# L'appareil : celui de ANDROID_SERIAL, sinon le seul que voit adb. Lancer le
# script après chaque démarrage de l'émulateur : un émulateur démarré en
# lecture seule (-read-only) oublie tout à l'arrêt.
set -euo pipefail

# Git Bash réécrirait /storage/... en chemin Windows dans les arguments d'adb.
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'

NOMBRE=60
CIBLE=/storage/emulated/0/Music/waveflow-benchmark
PAQUET=app.waveflow
# Ce que l'application lit de chaque morceau (MediaStoreMusicRepository), en
# plus du chemin et de la taille : des tags réécrits à taille égale changent
# l'ordre des titres ou la grille des albums sans toucher au fichier vu de
# l'extérieur. Restent dehors les colonnes qui changent à chaque séance sur
# un appareil identique : _id et date_added (le jeu est repoussé après chaque
# démarrage), date_modified (le scan est précédé d'un touch).
COLONNES_BIBLIOTHEQUE=_data:_size:title:artist:artist_id:album:album_id:duration:_display_name

source_dir="${1:-${WAVEFLOW_BENCH_MUSIQUE:-}}"
if [ -z "$source_dir" ] || [ ! -d "$source_dir" ]; then
  echo "usage : $0 <dossier de musique>   (ou WAVEFLOW_BENCH_MUSIQUE=<dossier>)" >&2
  echo "dossier introuvable : '${source_dir}'" >&2
  exit 2
fi

# adb : celui du PATH, sinon celui du SDK que désigne local.properties.
racine="$(cd "$(dirname "$0")/../.." && pwd)"
if command -v adb >/dev/null 2>&1; then
  adb=adb
else
  sdk=""
  if [ -f "$racine/local.properties" ]; then
    sdk="$(sed -n 's/^sdk\.dir=//p' "$racine/local.properties" | sed 's/\\:/:/; s/\\\\/\//g')"
  fi
  [ -n "$sdk" ] || { echo "adb introuvable : ni dans le PATH, ni de sdk.dir dans local.properties" >&2; exit 2; }
  if command -v cygpath >/dev/null 2>&1; then sdk="$(cygpath -u "$sdk")"; fi
  adb="$sdk/platform-tools/adb"
fi
a() { "$adb" "$@"; }

# 1. Le jeu de morceaux, toujours le même.
mapfile -t morceaux < <(find "$source_dir" -maxdepth 1 -type f -name '*.mp3' -print | LC_ALL=C sort | head -n "$NOMBRE")
if [ "${#morceaux[@]}" -ne "$NOMBRE" ]; then
  echo "il faut $NOMBRE fichiers .mp3 dans $source_dir ; il y en a ${#morceaux[@]}" >&2
  exit 1
fi
declare -a md5s
for i in "${!morceaux[@]}"; do
  md5s[i]="$(md5sum "${morceaux[$i]}" | cut -d' ' -f1)"
done
empreinte="$(for i in "${!morceaux[@]}"; do printf '%s\t%s\n' "$(basename "${morceaux[$i]}")" "${md5s[$i]}"; done |
  sha256sum | cut -c1-16)"
jeu_attendu="${WAVEFLOW_BENCH_JEU_ATTENDU:-}"
if [ -n "$jeu_attendu" ] && [ "$empreinte" != "$jeu_attendu" ]; then
  echo "le jeu de morceaux de $source_dir a l'empreinte $empreinte, pas $jeu_attendu :" >&2
  echo "les mesures ne se compareraient pas à la ligne de départ" >&2
  exit 1
fi

# 2. L'appareil démarré, puis son stockage partagé, qui ne se monte qu'après le
#    démarrage : on réessaie jusqu'à ce qu'on puisse y écrire ET que le
#    MediaStore réponde sur ce volume. Le premier vient avant le second : un
#    fichier poussé entre les deux a été retrouvé tronqué (160 Kio sur 8 Mio),
#    et son scan échouait sur « Can't find volume ».
# Le serveur adb lui-même rate parfois son premier démarrage (« could not
# read ok from ADB Server ») : quelques essais avant d'abandonner.
for _ in 1 2 3 4 5; do
  "$adb" start-server >/dev/null 2>&1 && break
  sleep 3
done
a wait-for-device
for _ in $(seq 1 100); do
  [ "$(a shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
  sleep 3
done
pret=0
for _ in $(seq 1 60); do
  if a shell "mkdir -p $CIBLE && touch $CIBLE/.pret && rm $CIBLE/.pret" >/dev/null 2>&1 &&
    a shell "content query --uri content://media/external/audio/media --projection _id --where '_id = -1'" 2>&1 |
    grep -q '^No result found'; then
    pret=1
    break
  fi
  sleep 2
done
[ "$pret" = 1 ] || { echo "le stockage ou le MediaStore de l'appareil reste indisponible : $CIBLE" >&2; exit 1; }

# 3. Pousser ce qui manque ou a changé — le contenu en fait foi, pas la taille :
#    des tags réécrits tiennent souvent dans le remplissage ID3 —, puis
#    scanner fichier par fichier : un scan de volume laisse is_music et la
#    durée vides, et la bibliothèque, qui filtre sur is_music, resterait vide.
#    Le `touch` force le scanner à relire les tags : il saute un fichier
#    inchangé depuis son dernier passage, même quand ce passage avait échoué.
md5_distant() { a shell "md5sum $1 2>/dev/null" | tr -d '\r' | cut -d' ' -f1 || true; }
pousses=0
for i in "${!morceaux[@]}"; do
  local_file="${morceaux[$i]}"
  # adb.exe est un programme Windows : sous Git Bash, MSYS_NO_PATHCONV le prive
  # de la conversion d'un chemin /c/…, qu'il faut donc faire ici.
  if command -v cygpath >/dev/null 2>&1; then local_file="$(cygpath -m "$local_file")"; fi
  distant="$CIBLE/$(printf 'bench-%03d.mp3' $((i + 1)))"
  if [ "${md5s[$i]}" != "$(md5_distant "$distant")" ]; then
    a push "$local_file" "$distant" >/dev/null || {
      echo "échec du push de $local_file vers $distant" >&2
      exit 1
    }
    pousses=$((pousses + 1))
    if [ "${md5s[$i]}" != "$(md5_distant "$distant")" ]; then
      echo "$distant diffère sur l'appareil de $local_file après le push" >&2
      exit 1
    fi
  fi
  a shell "touch $distant"
  resultat="$(a shell "content call --uri content://media --method scan_file --arg $distant" | tr -d '\r')"
  case "$resultat" in
    *STREAM=null*) echo "le scan de $distant n'a rien rendu : $resultat" >&2; exit 1 ;;
  esac
done

# 4. Ce que le MediaStore tient pour de la musique.
compter() {
  a shell "content query --uri content://media/external/audio/media --projection _id --where \"$1\"" |
    tr -d '\r' | grep -c '^Row:' || true
}
jeu="$(compter "_data LIKE '$CIBLE/%' AND is_music != 0 AND duration > 0")"
tous="$(compter "is_music != 0")"
if [ "$jeu" -ne "$NOMBRE" ]; then
  echo "le MediaStore ne tient que $jeu morceaux du jeu sur $NOMBRE" >&2
  exit 1
fi
# Toute la musique que l'application listera, jeu compris : chemin, taille et
# tags lus par l'application.
#
# Une ligne par morceau. `content query` écrit « Row: N … » par morceau, mais
# un tag qui contient un saut de ligne se poursuit sur les lignes suivantes :
# elles sont recollées à leur ligne « Row: », le saut écrit %0A et tout %
# d'origine écrit %25 : un saut de ligne dans un tag ne peut pas se confondre
# avec un « %0A » écrit en toutes lettres. Seul le \r de fin de ligne,
# qu'ajoute le terminal d'adb, est retiré : un \r au milieu d'un tag reste
# dans l'empreinte. Deux limites tiennent au format de `content query`, qui
# n'échappe rien : une ligne de suite qui commence elle-même par « Row: N »
# passe pour un nouveau morceau, et un tag qui contient « , artist=… »
# s'écrit comme deux colonnes. Aucun tag réel ne ressemble à cela.
lignes_du_mediastore() {
  awk '{ sub(/\r$/, ""); gsub(/%/, "%25") }
    /^Row: [0-9]+ / { if (n) print l; l = $0; sub(/^Row: [0-9]+ /, "", l); n = 1; next }
    n { l = l "%0A" $0 }
    END { if (n) print l }'
}
bibliotheque="$(a shell "content query --uri content://media/external/audio/media --projection $COLONNES_BIBLIOTHEQUE --where 'is_music != 0'" |
  lignes_du_mediastore | LC_ALL=C sort | sha256sum | cut -c1-16)"
bibliotheque_attendue="${WAVEFLOW_BENCH_BIBLIOTHEQUE_ATTENDUE:-}"
if [ -n "$bibliotheque_attendue" ] && [ "$bibliotheque" != "$bibliotheque_attendue" ]; then
  echo "la musique de l'appareil ($tous morceaux, dont $jeu du jeu) a l'empreinte $bibliotheque, pas $bibliotheque_attendue :" >&2
  echo "l'application listerait une autre bibliothèque que celle de la ligne de départ" >&2
  exit 1
fi

# 5. La permission audio, si l'application est déjà là. Les scénarios
#    l'accordent de nouveau : Gradle désinstalle l'application après chaque
#    passe, ce qui la retire.
if a shell pm path "$PAQUET" >/dev/null 2>&1; then
  a shell pm grant "$PAQUET" android.permission.READ_MEDIA_AUDIO
  permission="accordée à $PAQUET"
else
  permission="$PAQUET pas encore installé : les scénarios l'accorderont"
fi

# 6. Couper le réseau de l'appareil. L'application mesurée ne lit que la
#    bibliothèque de l'appareil ; les services Google de l'image, eux, se
#    réveillent au fil de la séance pour leurs mises à jour, remplissent la
#    mémoire de 4 Go de l'AVD et la font swapper : une série mesurée ainsi
#    sortait trois fois plus lente que la précédente. Pour le rétablir :
#    adb shell svc wifi enable && adb shell svc data enable
#    Le récapitulatif final le rappelle ; si le script s'arrête avant, sur
#    une erreur ou tué par un signal, ce rappel part sur stderr. Un drapeau
#    en décide, pas `$?` : tué par SIGTERM pendant une commande adb, le
#    script entre dans le trap avec `$?` à 0. INT, TERM et HUP sont en plus
#    changés en sorties, pour que la fin sur un signal passe toujours par le
#    trap EXIT ; bash attend la fin de la commande adb en cours avant de les
#    traiter. Une préparation réussie laisse le réseau coupé.
preparation_finie=0
rappeler_le_reseau() {
  if [ "$preparation_finie" != 1 ]; then
    echo "le réseau de l'appareil a pu rester coupé ; pour le rétablir : adb shell svc wifi enable && adb shell svc data enable" >&2
  fi
}
trap rappeler_le_reseau EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
trap 'exit 129' HUP
a shell svc wifi disable
a shell svc data disable

# 7. Laisser l'appareil se calmer. Juste après le démarrage et les scans, la
#    charge reste haute plusieurs minutes ; une série lancée dessus a vu
#    SystemUI ne plus répondre, et sa boîte de dialogue couvrir l'écran de
#    tous les scénarios. On attend une charge sur une minute sous 1,5.
calme=0
for _ in $(seq 1 60); do
  charge="$(a shell cat /proc/loadavg | tr -d '\r' | cut -d' ' -f1)"
  if awk -v c="$charge" 'BEGIN { exit !(c < 1.5) }'; then
    calme=1
    break
  fi
  sleep 10
done

echo "jeu de morceaux : $NOMBRE fichiers ($pousses poussés), empreinte $empreinte"
echo "musique dans le MediaStore : $tous morceaux, dont $jeu du jeu ; empreinte de la bibliothèque $bibliotheque"
echo "permission audio : $permission"
echo "réseau de l'appareil coupé ; pour le rétablir : adb shell svc wifi enable && adb shell svc data enable"
if [ "$calme" = 1 ]; then
  echo "appareil calme : charge $charge sur une minute"
  preparation_finie=1
else
  echo "ATTENTION : la charge de l'appareil reste à $charge après 10 min ; mesurer maintenant fausserait les chiffres" >&2
  exit 1
fi
