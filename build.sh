#!/usr/bin/env bash
# Build, test, package. Needs only a JDK (17+).
set -euo pipefail
cd "$(dirname "$0")"
rm -rf out && mkdir -p out/classes out/test
javac -d out/classes src/main/java/search/*.java
javac -cp out/classes -d out/test src/test/java/search/*.java
java -cp out/classes:out/test search.AllTests
printf 'Main-Class: search.Main\n' > out/manifest.txt
jar cfm out/search-engine.jar out/manifest.txt -C out/classes .
echo "Built out/search-engine.jar"
