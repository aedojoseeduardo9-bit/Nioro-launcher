#!/usr/bin/env bash
# Capturas de Nioro Box (panel de escritorio). Se carga desde screens.sh (prefs, start, shot, back, hold).
# El panel va en horizontal: 2340x1080.
echo "== Nioro Box"
B="box.on=1,box.when=1,box.night=0"
# 1) como lo haría el usuario: modo Box «al pulsar Inicio» y la tecla Inicio (queda anotado qué se abrió)
timeout 20 adb shell cmd package set-home-activity $P/.MainActivity 2>&1 | head -3
SVALS="$B" prefs 0; start; timeout 20 adb shell input keyevent 3; sleep 6
echo "tras pulsar Inicio:"; timeout 20 adb shell dumpsys activity activities | grep -m3 -E "mResumedActivity|topResumedActivity"
shot b00_tecla_inicio 1
# 2) el resto de capturas abre el panel directamente
bopen() { SVALS="$B${1:+,$1}" prefs 0; timeout 60 adb shell am start -W -n $P/.MainActivity --ez box true > /dev/null 2>&1; sleep 9; }
bnext() { timeout 20 adb shell input swipe 2000 540 300 540 250; }
bopen; shot b01_inicio 2
bnext; shot b02_ambiente 3
bnext; shot b03_diario 3
bnext; shot b04_mesita 3
bnext; shot b05_mundo 3
# modo edición: mantener pulsado
hold 1170 700; shot b06_edicion 3
# hojas «+ Widget» y «+ Página» (botones de arriba a la derecha)
timeout 20 adb shell input tap 1146 73; shot b06b_widgets 2; back
timeout 20 adb shell input tap 1370 73; shot b06c_plantillas 2; back
back; sleep 1
# página «Diario»: temporizador de 1 minuto y una tarea marcada
bopen; bnext; sleep 2; bnext; sleep 2
shot b07_diario_antes 2
bopen "box.night=2,box.nightfrom=0,box.nightto=23"; shot b08_noche 2
bopen "box.look=1,box.bg=1"; shot b09_redondeadas_negro 2
bopen "box.look=4,box.bg=2"; shot b10_continuo_azul 2
bopen "box.orient=1"; shot b11_vertical 3
timeout 20 adb shell input swipe 950 1200 100 1200 250; shot b12_vertical_ambiente 3
timeout 20 adb shell input swipe 950 1200 100 1200 250; shot b13_vertical_diario 3
back
echo "-- cierres de Nioro (Box)"
adb logcat -d -s AndroidRuntime:E | grep -A30 "FATAL EXCEPTION" | head -60

# ---------------------------------------------------------------- widgets nuevos y Nioro Box como pantalla de inicio
echo "== Nioro Box: widgets nuevos"
for f in b01_inicio b03_diario; do
  timeout 20 adb push shots/$f.png /sdcard/Pictures/nioro_$f.png > /dev/null 2>&1
  # que la galería del sistema (MediaStore) las vea: varias formas según la versión
  for comp in com.android.providers.media.module/com.android.providers.media.MediaReceiver com.google.android.providers.media.module/com.android.providers.media.MediaReceiver; do
    timeout 20 adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/nioro_$f.png -n $comp > /dev/null 2>&1
  done
  timeout 20 adb shell content call --uri content://media --method scan_file --arg /sdcard/Pictures/nioro_$f.png > /dev/null 2>&1
done
sleep 3
# adb push las deja "pendientes" (is_pending=1) y Android las oculta a las demás apps: se marcan como terminadas
timeout 20 adb shell content update --uri content://media/external/images/media --bind is_pending:i:0 --where "owner_package_name=\'com.android.shell\'" 2>&1 | tail -2
echo "fotos en MediaStore:"; timeout 20 adb shell content query --uri content://media/external/images/media --projection _id:_display_name 2>&1 | tail -3
timeout 20 adb shell pm grant $P android.permission.READ_EXTERNAL_STORAGE
timeout 20 adb shell pm grant $P android.permission.READ_CONTACTS
echo "permiso de fotos de la app:"
timeout 20 adb shell dumpsys package $P | grep -E "READ_EXTERNAL_STORAGE|READ_MEDIA_IMAGES" | head -6
timeout 20 adb shell appops get $P READ_EXTERNAL_STORAGE 2>&1 | head -3
timeout 20 adb shell appops get $P LEGACY_STORAGE 2>&1 | head -3
echo "detalle de las fotos en MediaStore:"
timeout 20 adb shell content query --uri content://media/external/images/media --projection _id:owner_package_name:is_pending:is_trashed:volume_name:relative_path:mime_type 2>&1 | tail -4
# páginas del panel (archivo nioro_box.xml); $1 = nombre de la página que va primera
boxpages() {
  python3 - "$1" > box.xml <<'PY'
import json, sys
from xml.sax.saxutils import escape
pages = [
 {"n": "Herramientas", "i": [["calc",0,0,3,6],["toggles",3,0,9,2],["search",3,2,9,1],["screentime",3,3,5,3],["currency",8,3,4,3]]},
 {"n": "Recuerdos", "i": [["photos",0,0,6,6],["countdown",6,0,3,3],["habits",9,0,3,3],["contacts",6,3,6,3]]},
 {"n": "Noticias", "i": [["news",0,0,7,6],["weather",7,0,5,2],["currency",7,2,5,4]]},
 {"n": "Inicio del móvil", "i": [["clock",0,0,6,2],["photos",6,0,6,3],["search",0,2,6,1],["apps",0,3,6,3],["contacts",6,3,6,3]]},
]
k = [p["n"] for p in pages].index(sys.argv[1]) if sys.argv[1] in [p["n"] for p in pages] else 0
pages = pages[k:] + pages[:k]
print("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>")
print("<map>")
print('    <string name="pages">%s</string>' % escape(json.dumps(pages, ensure_ascii=False)))
print('    <boolean name="homeSeeded" value="true" />')
print("</map>")
PY
  timeout 30 adb push box.xml /data/local/tmp/nb.xml > /dev/null 2>&1
  timeout 30 adb shell "chmod 644 /data/local/tmp/nb.xml; run-as $P cp /data/local/tmp/nb.xml shared_prefs/nioro_box.xml"
}
# abre el panel con la página [$1] delante
bpage() { SVALS="$B" prefs 0; boxpages "$1"; timeout 60 adb shell am start -W -n $P/.MainActivity --ez box true > /dev/null 2>&1; sleep 12; }
bpage Herramientas; shot bn01_herramientas 2
bpage Recuerdos; shot bn02_recuerdos 2
# la foto: un toque la amplía; otro, la abre en la galería
timeout 20 adb shell input tap 600 540; shot bn03_foto_ampliada 2
timeout 20 adb shell input tap 1170 480; shot bn04_abre_galeria 4
back; sleep 2
bpage Noticias; shot bn05_noticias 6
echo "-- registro de Nioro Box"; adb logcat -d -s NioroBox | tail -20
echo "-- cierres (widgets nuevos)"
adb logcat -d -s AndroidRuntime:E | grep -A30 "FATAL EXCEPTION" | head -60

echo "== Nioro Box como pantalla de inicio"
SVALS="$B,home.screen=7" prefs 0; boxpages "Inicio del móvil"; start; sleep 4
shot bh01_inicio_box 1
back; shot bh02_tras_atras 2
timeout 20 adb shell input swipe 950 1200 100 1200 250; shot bh03_pagina2 3
timeout 20 adb shell input keyevent 3; sleep 3; shot bh04_tecla_inicio 1
echo "-- cierres (Box como inicio)"
adb logcat -d -s AndroidRuntime:E | grep -A30 "FATAL EXCEPTION" | head -60
