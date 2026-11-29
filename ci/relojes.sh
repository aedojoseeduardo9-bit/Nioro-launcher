# Relojes: cada diseño (0..40) en el inicio, recortado a la parte de arriba (reloj y primera fila de
# iconos) para ver que se dibuja bien y que no se pisa con los iconos. Se cambia con «--ei reloj N»
# (solo funciona en la versión de pruebas).
echo "== Relojes"
SVALS="home.screen=0" prefs 0; start
for n in $(seq 0 40); do
  nn=$(printf %02d $n)
  timeout 20 adb shell am start -n $P/.MainActivity --ei reloj $n > /dev/null 2>&1
  sleep 1.8
  timeout 30 adb exec-out screencap -p > shots/rl_tmp.png
  ffmpeg -loglevel error -y -i shots/rl_tmp.png -vf "crop=1080:1300:0:0,scale=540:-1" "shots/rl$nn.png" && echo "captura rl$nn"
done
rm -f shots/rl_tmp.png
# Cápsula (6): pantalla entera, su menú (mantener pulsado el reloj) y con el cristal de la fecha apagado
timeout 20 adb shell am start -n $P/.MainActivity --ei reloj 6 > /dev/null 2>&1; shot rl_capsula 2
hold 540 230; shot rl_capsula_menu 3; back
SVALS="home.screen=0,glass.1.vis=0" prefs 0; start
timeout 20 adb shell am start -n $P/.MainActivity --ei reloj 6 > /dev/null 2>&1; shot rl_capsula_sin_cristal 2
# el menú del reloj con las miniaturas de los diseños nuevos (pestaña Diseños, desplazada al final)
SVALS="home.screen=0" prefs 0; start
timeout 20 adb shell am start -n $P/.MainActivity --ei reloj 30 > /dev/null 2>&1; sleep 2
hold 540 330; sleep 2
for s in 1 2 3; do timeout 20 adb shell input swipe 950 1800 100 1800 250; sleep 0.8; done
shot rl_menu_nuevos 2; back
echo "-- cierres (relojes)"
adb logcat -d -s AndroidRuntime:E | grep -A30 "FATAL EXCEPTION" | head -60
