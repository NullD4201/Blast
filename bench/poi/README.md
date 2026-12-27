# 15-2단계 POI 회귀 시험

JDK 25에서 [기존 시험 준비](../load/README.md)를 완료한 뒤 저장소 루트에서 실행한다. 플러그인이 고정 좌표의 블록을 덮어쓰므로 운영 서버에 설치하지 않는다. 실행기는 127.0.0.1:29716에만 바인딩하며 회차 폴더가 이미 있으면 중단한다. 저장 시험은 15단계 신규 S 60명 1회차의 월드를 복제한다.

~~~powershell
$root = "run/stage15-2"
New-Item -Type Directory -Force $root
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$root/classes" bench/poi/PoiProbe.java
jar cf "$root/poiprobe.jar" -C "$root/classes" . -C bench/poi plugin.yml
# $jar는 검증 대상 서버 JAR 경로
python -B bench/poi/check.py $jar frame-new
python -B bench/poi/check.py $jar frame-saved --saved
~~~

직접 교체, 흑요석 틀 생성과 파괴, 물리 이벤트 중 같은 좌표를 공기로 교체하는 일반·지연 경로, 정상 종료 후 별도 JVM의 재로드를 검사한다. 물리 이벤트 검사는 콜백이 실제로 실행돼야 통과한다. 회차별 write.txt와 restart.txt의 POITEST PASS 검사 수가 순서대로 99, 102, 16, 16, 9이고 오류가 없어야 한다. 오류를 재현한 서버도 종료 후 다시 열어 저장된 상태를 확인한다.
