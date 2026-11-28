#!/usr/bin/env bash
# Capturas de Nioro Box (panel de escritorio). Se carga desde screens.sh (prefs, start, shot, back, hold).
# El panel va en horizontal: 2340x1080. Se abre como lo haría el usuario: modo Box «al pulsar Inicio» y tecla Inicio.
echo "== Nioro Box"
timeout 20 adb shell cmd package set-home-activity $P/.MainActivity > /dev/null 2>&1
B="box.on=1,box.when=1"
bopen() { SVALS="$B${1:+,$1}" prefs 0; start; timeout 20 adb shell input keyevent 3; sleep 7; }
bnext() { timeout 20 adb shell input swipe 2000 540 300 540 250; }
bopen; shot b01_inicio 2
bnext; shot b02_ambiente 3
bnext; shot b03_diario 3
bnext; shot b04_mesita 3
bnext; shot b05_mundo 3
# modo edición: mantener pulsado
hold 1170 700; shot b06_edicion 3
back; sleep 1
# página «Diario»: temporizador de 1 minuto y una tarea marcada
bopen; bnext; sleep 2; bnext; sleep 2
shot b07_diario_antes 2
bopen "box.night=2,box.nightfrom=0,box.nightto=23"; shot b08_noche 2
bopen "box.look=1,box.bg=1"; shot b09_redondeadas_negro 2
bopen "box.look=4,box.bg=2"; shot b10_continuo_azul 2
bopen "box.orient=1"; shot b11_vertical 3
back
echo "-- cierres de Nioro (Box)"
adb logcat -d -s AndroidRuntime:E | grep -A30 "FATAL EXCEPTION" | head -60
