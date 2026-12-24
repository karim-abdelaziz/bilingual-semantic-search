#!/usr/bin/env bash
# Measures search quality and speed on XQuAD and writes benchmark/results.md. Needs Docker, Java 21 and Maven.
# Downloads 2.2 MB of questions once and, unless Docker has it cached, the 490 MB model.
set -euo pipefail
cd "$(dirname "$0")/.."

# XQuAD by Google DeepMind, CC BY-SA 4.0, pinned to one commit. Not part of this repository.
source=https://raw.githubusercontent.com/google-deepmind/xquad/7d30520c717524000f0d9d2f9c10a069acd9d285
mkdir -p benchmark/data
for file in xquad.ar.json xquad.en.json; do
  [ -f "benchmark/data/$file" ] || curl -fsS --retry 3 -o "benchmark/data/$file" "$source/$file"
done
(cd benchmark/data && sha256sum -c ../xquad.sha256)

[ -f models/e5/model.onnx ] || docker build --target model --output models/e5 .

EMBEDDING_MODEL_DIR="$PWD/models/e5" mvn -q -pl search-service -am test \
  -Dtest=SearchBenchmark -Dsurefire.failIfNoSpecifiedTests=false
cat benchmark/results.md
