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
# Las fotos de prueba: copiadas por /sdcard (adb push) quedan "pendientes" (is_pending=1) y Android las
# oculta a las demás apps. Con root se copian directo al almacenamiento y el escáner las añade terminadas.
timeout 30 adb root > /dev/null 2>&1; timeout 60 adb wait-for-device; sleep 3
for f in b01_inicio b03_diario; do
  if [ "$(timeout 20 adb shell id -u | tr -d '\r')" = "0" ]; then
    timeout 20 adb push shots/$f.png /data/media/0/Pictures/nioro_$f.png > /dev/null 2>&1
    timeout 20 adb shell "chown media_rw:media_rw /data/media/0/Pictures/nioro_$f.png; chmod 664 /data/media/0/Pictures/nioro_$f.png; restorecon /data/media/0/Pictures/nioro_$f.png" > /dev/null 2>&1
  else
    timeout 20 adb push shots/$f.png /sdcard/Pictures/nioro_$f.png > /dev/null 2>&1
  fi
  timeout 20 adb shell content call --uri content://media --method scan_file --arg /storage/emulated/0/Pictures/nioro_$f.png 2>&1 | tail -1
done
sleep 3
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
# editar en vertical: no debe girar; la lista de widgets, grande y desplazable
SVALS="$B,home.screen=7" prefs 0; boxpages "Inicio del móvil"; start; sleep 4
hold 540 1300; shot bh05_editar_vertical 2
timeout 20 adb shell input tap 190 222; shot bh06_lista_widgets 2
timeout 20 adb shell input swipe 540 1900 540 800 500; shot bh07_lista_desplazada 2
back; sleep 1; back; sleep 2
# (am start -S: el launcher es el inicio y Android lo reabre al pararlo, antes de copiar los ajustes;
#  con -S se para otra vez y arranca ya con los ajustes nuevos)
fstart() { timeout 60 adb shell am start -S -W -n $P/.MainActivity "$@" > /dev/null 2>&1; sleep 9; }
# abrir una app, cerrarla y volver a abrirla (3 veces): cada vez debe quedar delante la app, no el launcher
echo "== abrir, cerrar y volver a abrir"
SVALS="home.screen=0" prefs 0; fstart; shot bq00_clasico 1
for k in 1 2 3; do
  timeout 20 adb shell input tap 135 700; sleep 3
  echo "vez $k: $(timeout 20 adb shell dumpsys window | grep -m1 mCurrentFocus | tr -d '\r')"
  back; sleep 2
done
# lo mismo desde la vista de apps
for k in 1 2; do
  swipe_up; sleep 2; timeout 20 adb shell input tap 135 700; sleep 3
  echo "vista de apps, vez $k: $(timeout 20 adb shell dumpsys window | grep -m1 mCurrentFocus | tr -d '\r')"
  back; sleep 2
done
# basurero en Zen, Barra lateral y Minimalista (modo «Quitar apps») y nada en «Sin cajón» (Tarjetas ya no existe)
SVALS="home.screen=5" prefs 0; fstart --ez quitar true; shot bq01_quitar_zen 1
SVALS="home.screen=6" prefs 0; fstart --ez quitar true; shot bq02_quitar_barra 1
SVALS="home.screen=4" prefs 0; fstart --ez quitar true; shot bq03_quitar_minimal 1
SVALS="home.screen=1" prefs 0; fstart; hold 540 1750; shot bq04_sin_cajon_edicion 2; back
SVALS="home.screen=0" prefs 0; fstart; hold 540 1750; shot bq05_clasico_edicion 2
# tocar el basurero del primer icono (Teléfono): debe desaparecer del inicio
timeout 20 adb shell input tap 178 711; sleep 2; shot bq06_clasico_quitado 1; back
echo "-- cierres (basurero y reabrir)"
adb logcat -d -s AndroidRuntime:E | grep -A30 "FATAL EXCEPTION" | head -60
# Gaming Mode: intro al entrar, la interfaz, cambiar de categoría, columna y apagado al salir
echo "== Gaming Mode"
SVALS="home.screen=0" prefs 0; fstart
timeout 20 adb shell am start -n $P/.MainActivity --ez gaming true > /dev/null 2>&1
sleep 0.9; timeout 30 adb exec-out screencap -p > shots/bg01_intro_a.png; echo "captura bg01_intro_a"
sleep 0.2; timeout 30 adb exec-out screencap -p > shots/bg02_intro_b.png; echo "captura bg02_intro_b"
shot bg03_gaming 3
timeout 20 adb shell input swipe 1500 500 900 500 200; shot bg04_categoria_apps 2
timeout 20 adb shell input swipe 1200 700 1200 450 200; shot bg05_columna 2
timeout 20 adb shell input swipe 700 500 1600 500 200; sleep 1; timeout 20 adb shell input swipe 700 500 1600 500 200; shot bg06_ajustes 2
# panel «Tema y fondo» dentro del Gaming Mode (pantalla 2400×1080: u = 10,8 px)
# «Tema y fondo» es la 2.ª fila de Ajustes: un toque la elige (sube a y=572) y otro la abre
timeout 20 adb shell input tap 576 718; sleep 0.8; timeout 20 adb shell input tap 576 572; shot bg10_tema_panel 1.5
timeout 20 adb shell input tap 1900 373; shot bg11_tema_colores 1.2
timeout 20 adb shell input tap 2231 603; shot bg12_tema_rosa 1.5
timeout 20 adb shell input tap 1700 150; sleep 0.8; timeout 20 adb shell input tap 1900 535; shot bg13_tema_fondos 1.2
timeout 20 adb shell input tap 1900 630; shot bg14_tema_resplandor 1.5
timeout 20 adb shell input tap 1900 765; shot bg15_tema_fondo_tel 1.5
timeout 20 adb shell input keyevent 4; sleep 0.6; timeout 20 adb shell input keyevent 4; shot bg16_tema_cerrado 1.5
timeout 20 adb shell am start -n $P/.MainActivity --ez gaming true > /dev/null 2>&1
sleep 0.6; timeout 30 adb exec-out screencap -p > shots/bg07_salida.png; echo "captura bg07_salida"
shot bg08_vuelta_clasico 3
timeout 60 adb shell am start -S -W -n $P/.SettingsActivity --ei page 0 > /dev/null 2>&1; sleep 6
timeout 20 adb shell input swipe 540 1900 540 900 500; sleep 2; shot bg09_ajustes_modos 1
echo "-- cierres (Gaming Mode)"
adb logcat -d -s AndroidRuntime:E | grep -A30 "FATAL EXCEPTION" | head -60
# Ajustes > Pantalla de inicio: solo los ajustes del modo elegido
timeout 60 adb shell am start -S -W -n $P/.SettingsActivity --ei page 0 > /dev/null 2>&1; sleep 6
timeout 20 adb shell input swipe 540 1900 540 700 500; sleep 2; shot bh08_ajustes_modo_box 1
SVALS="$B,home.screen=2" prefs 0; timeout 60 adb shell am start -S -W -n $P/.SettingsActivity --ei page 0 > /dev/null 2>&1; sleep 6
timeout 20 adb shell input swipe 540 1900 540 700 500; sleep 2; shot bh09_ajustes_modo_mosaico 1
SVALS="$B,home.screen=0" prefs 0; timeout 60 adb shell am start -S -W -n $P/.SettingsActivity --ei page 0 > /dev/null 2>&1; sleep 6
timeout 20 adb shell input swipe 540 1900 540 700 500; sleep 2; shot bh10_ajustes_modo_clasico 1
echo "-- cierres (Box como inicio)"
adb logcat -d -s AndroidRuntime:E | grep -A30 "FATAL EXCEPTION" | head -60
