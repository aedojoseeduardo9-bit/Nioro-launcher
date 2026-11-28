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
