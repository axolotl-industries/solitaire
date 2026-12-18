#!/usr/bin/env bash
# Rebuild the verified-winnable deal lists in app/src/main/assets/deals.
# Needs kotlinc (2.1) and a JDK on the PATH. Usage: tools/deals/generate.sh [variant ...]
set -e
cd "$(dirname "$0")/../.."
ENGINE=app/src/main/java/industries/axolotl/solitaire/engine
kotlinc $ENGINE/*.kt $ENGINE/solver/*.kt tools/deals/Gen.kt -include-runtime -d build/gen.jar
mkdir -p app/src/main/assets/deals
run() { java -Xss256m -cp build/gen.jar GenKt "$1" 1 1000000 "$2" "$3" > "app/src/main/assets/deals/$1.txt"; }
for v in ${@:-klondike1 klondike2 klondike3 pyramid1 pyramid2 pyramid3 spider1 spider2 spider4}; do
  case $v in
    klondike*) run $v 250000 5000 ;;
    spider4) run $v 3000000 500 ;;
    *) run $v 300000 3000 ;;
  esac
done
