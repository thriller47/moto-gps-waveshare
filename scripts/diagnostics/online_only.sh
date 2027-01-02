#!/bin/sh
# Invoked by online-only.ps1 with the app stopped. Each volume has its own
# recovery journal, on the same filesystem as the data being renamed.
set -eu
action=${1:?operation}
volume=${2:?volume}
session=${3:?session}
case "$session" in *[!0-9-]*|'') exit 2;; esac
case "$volume" in
    internal)
        paths='files/maps files/routing files/motomap-next files/photon files/road-dna files/road-index files/speedpack files/osmdroid files/tiles cache/osmdroid cache/tiles osmdroid'
        ;;
    external)
        paths='maps routing motomap-next photon road-dna road-index speedpack osmdroid tiles'
        ;;
    *) exit 2;;
esac
state=.moto-online-test
archive=.moto-online-retained-$session
fail() { echo "ERRORE [$volume]: $*" >&2; exit 1; }
exists() { [ -e "$1" ] || [ -L "$1" ]; }
safe_dir() {
    [ ! -L "$1" ] || fail "Link simbolico: $1"
    if exists "$1"; then [ -d "$1" ] || fail "Non e una cartella: $1"; fi
}
key() { printf '%s' "$1" | tr / _; }
plan_value() {
    k=$(key "$1")
    [ -f "$state/plan/$k" ] && [ ! -L "$state/plan/$k" ] ||
        fail "Journal mancante: $1"
    v=$(cat "$state/plan/$k")
    case "$v" in present|absent) printf '%s' "$v";; *) fail "Journal non valido: $1";; esac
}
move_dir() {
    [ -d "$1" ] && [ ! -L "$1" ] && ! exists "$2" ||
        fail "Origine/destinazione non sicure: $1 -> $2"
    mv -n "$1" "$2" || fail "Spostamento fallito: $1"
    ! exists "$1" && [ -d "$2" ] || fail "Spostamento non confermato: $1"
}
check_paths() {
    [ -d . ] && [ -r . ] && [ -w . ] || fail "Volume non accessibile"
    safe_dir "$state"
    if [ "$volume" = internal ]; then
        safe_dir files; safe_dir cache
        [ -d files ] || fail "files non disponibile"
    fi
    for p in $paths; do safe_dir "$p"; done
}
check_osmdroid() {
    # Never move paths outside the app's own roots. If the stored osmdroid
    # paths are custom/shared, refuse this procedure rather than imply a cold cache.
    [ "$volume" = internal ] || return 0
    pref=shared_prefs/com.motogps.android_preferences.xml
    [ -f "$pref" ] || return 0
    lines=$(grep -E 'name="osmdroid\.(basePath|cachePath)"' "$pref" || true)
    [ -n "$lines" ] || return 0
    values=$(printf '%s\n' "$lines" | sed -n 's/.*>\([^<]*\)<\/string>.*/\1/p')
    [ -n "$values" ] || fail "Configurazione osmdroid non riconosciuta"
    for v in $values; do
        case "$v" in
            /data/data/com.motogps.android/files/osmdroid|/data/data/com.motogps.android/files/osmdroid/*|/data/data/com.motogps.android/cache/osmdroid|/data/data/com.motogps.android/cache/osmdroid/*|/data/data/com.motogps.android/osmdroid|/data/data/com.motogps.android/osmdroid/*|/data/user/0/com.motogps.android/files/osmdroid|/data/user/0/com.motogps.android/files/osmdroid/*|/data/user/0/com.motogps.android/cache/osmdroid|/data/user/0/com.motogps.android/cache/osmdroid/*|/data/user/0/com.motogps.android/osmdroid|/data/user/0/com.motogps.android/osmdroid/*|/storage/emulated/0/Android/data/com.motogps.android/files/osmdroid|/storage/emulated/0/Android/data/com.motogps.android/files/osmdroid/*|/sdcard/Android/data/com.motogps.android/files/osmdroid|/sdcard/Android/data/com.motogps.android/files/osmdroid/*) ;;
            *) fail "Cache osmdroid personalizzata/condivisa: $v (non modificata)";;
        esac
    done
}
preflight() {
    check_paths
    ! exists "$state" || fail "Test precedente presente: eseguire Ripristina"
    if [ "$volume" = internal ]; then
        ! exists files/.mn11-packages || fail "Ripristinare prima V4 con mn09.ps1 Ripristina"
        check_osmdroid
    fi
    echo "PREFLIGHT OK [$volume]"
}
restore_check() {
    check_paths
    ! exists "$archive" || fail "Archivio gia presente: $archive"
    if ! exists "$state"; then return 0; fi
    for d in plan original generated; do safe_dir "$state/$d"; done
    if ! exists "$state/plan-ready"; then
        # No data may move before plan-ready exists.
        [ ! -d "$state/original" ] || [ -z "$(ls -A "$state/original")" ] ||
            fail "Journal incompleto con dati originali: non modifico nulla"
        return 0
    fi
    [ -f "$state/plan-ready" ] && [ ! -L "$state/plan-ready" ] || fail "Journal non valido"
    for p in $paths; do
        k=$(key "$p")
        o="$state/original/$k"; g="$state/generated/$k"
        safe_dir "$o"; safe_dir "$g"
        case "$(plan_value "$p")" in
            present)
                if exists "$o"; then
                    if exists "$p" && exists "$g"; then fail "Conflitto: $p"; fi
                else
                    if [ -f "$state/isolated" ] && [ ! -f "$state/restoring" ]; then
                        fail "Originale isolato mancante: $p"
                    fi
                    exists "$p" || fail "Originale mancante: $p"
                fi
                ;;
            absent)
                ! exists "$o" || fail "Originale inatteso: $p"
                if exists "$p" && exists "$g"; then fail "Conflitto: $p"; fi
                ;;
        esac
    done
}
case "$action" in
    stato)
        check_paths
        if [ -f "$state/restoring" ]; then echo "[$volume] RIPRISTINO PARZIALE: ripetere Ripristina"
        elif [ -f "$state/isolated" ]; then echo "[$volume] ISOLATO"
        elif exists "$state"; then echo "[$volume] PARZIALE: Ripristina prima di avviare"
        else echo "[$volume] NORMALE"; fi
        for p in $paths; do
            k=$(key "$p")
            live=no; held=no
            if exists "$p"; then live=si; fi
            if exists "$state/original/$k"; then held=si; fi
            echo "  $p attivo=$live conservato=$held"
        done
        ;;
    preflight) preflight;;
    isola)
        preflight
        mkdir "$state"
        mkdir "$state/plan" "$state/original" "$state/generated"
        for p in $paths; do
            k=$(key "$p")
            if exists "$p"; then printf 'present\n'; else printf 'absent\n'; fi > "$state/plan/$k"
        done
        touch "$state/plan-ready"
        for p in $paths; do
            k=$(key "$p")
            if [ "$(plan_value "$p")" = present ]; then move_dir "$p" "$state/original/$k"; fi
        done
        for p in $paths; do ! exists "$p" || fail "Dati ancora attivi: $p"; done
        touch "$state/isolated"
        echo "ISOLAMENTO OK [$volume]"
        ;;
    restore-check) restore_check;;
    ripristina)
        restore_check
        if ! exists "$state"; then echo "NESSUN TEST [$volume]"; exit 0; fi
        if [ -f "$state/plan-ready" ]; then
            touch "$state/restoring"
            for p in $paths; do
                k=$(key "$p")
                o="$state/original/$k"; g="$state/generated/$k"
                v=$(plan_value "$p")
                if [ "$v" = absent ] || exists "$o"; then
                    if exists "$p"; then move_dir "$p" "$g"; fi
                    if [ "$v" = present ]; then
                        case "$p" in */*) mkdir -p "${p%/*}";; esac
                        move_dir "$o" "$p"
                    fi
                fi
            done
            for p in $paths; do
                k=$(key "$p")
                ! exists "$state/original/$k" || fail "Originale ancora isolato: $p"
                if [ "$(plan_value "$p")" = present ]; then exists "$p" || fail "Originale non ripristinato: $p"
                else ! exists "$p" || fail "Dati di prova ancora attivi: $p"; fi
            done
        fi
        move_dir "$state" "$archive"
        echo "RIPRISTINO OK [$volume]; nuove cache conservate in $archive/generated"
        ;;
    *) fail "Operazione sconosciuta";;
esac
