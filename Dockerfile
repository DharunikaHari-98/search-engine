FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY . .
RUN bash ./build.sh && bash ./scripts/fetch-corpus.sh && java -Xmx2g -jar out/search-engine.jar index corpus out/books.idx

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd -r -u 10001 se
COPY --from=build /app/out/search-engine.jar /app/out/books.idx ./
USER 10001
ENV BIND_ADDRESS=0.0.0.0
EXPOSE 8095
ENTRYPOINT ["java", "-Xmx1g", "-jar", "search-engine.jar", "serve", "books.idx", "8095"]
