# syntax=docker/dockerfile:1
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY . .
# Tests need Docker themselves, so they run outside the image build: mvn verify
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package

FROM scratch AS model
# Pinned to one revision and verified, so every build gets the same model. MIT licence.
ARG MODEL=https://huggingface.co/intfloat/multilingual-e5-small/resolve/614241f622f53c4eeff9890bdc4f31cfecc418b3/onnx
ADD --chmod=644 --checksum=sha256:ca456c06b3a9505ddfd9131408916dd79290368331e7d76bb621f1cba6bc8665 ${MODEL}/model.onnx /model.onnx
ADD --chmod=644 --checksum=sha256:0b44a9d7b51c3c62626640cda0e2c2f70fdacdc25bbbd68038369d14ebdf4c39 ${MODEL}/tokenizer.json /tokenizer.json

FROM eclipse-temurin:21-jre AS runtime
RUN useradd --system --no-create-home app
WORKDIR /app
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50 -XX:+ExitOnOutOfMemoryError"
USER app
ENTRYPOINT ["java", "-jar", "app.jar"]

FROM runtime AS ingestion-service
COPY --from=build /src/ingestion-service/target/ingestion-service.jar app.jar

FROM runtime AS search-service
COPY --from=model / /models/e5/
ENV EMBEDDING_MODEL_DIR=/models/e5 DJL_CACHE_DIR=/tmp/djl
COPY --from=build /src/search-service/target/search-service.jar app.jar
