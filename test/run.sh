#!/bin/sh
# Runs the connection against a make-believe brush. Needs a JDK and org.json's classes: sh test/run.sh path/to/json
cd "$(dirname "$0")/.." && rm -rf /tmp/t && mkdir -p /tmp/t
P=app/src/main/java/com/migaki/brush
javac -nowarn -d /tmp/t -cp "$1" $P/Condor.java $P/Mouth.java $P/Session.java $P/Handle.java $P/Live.java test/com/migaki/brush/LinkTest.java && java -cp "/tmp/t:$1" com.migaki.brush.LinkTest
