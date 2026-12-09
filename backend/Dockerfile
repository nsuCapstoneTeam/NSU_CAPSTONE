# 시연 서버용 backend 이미지(ADR-006 §9, 시연 환경 ADR demo_environment/02).
# 빌드 맥락은 backend/ 폴더다: docker build -f backend/Dockerfile backend
# 기반 이미지는 태그와 다이제스트를 함께 고정한다. 올릴 때는 이 줄의 다이제스트만 바꾼다.

FROM eclipse-temurin:25-jdk@sha256:52caa0722fa695e3a66e032aaae9d3aac46662fdb8b63dfa81456050226eed75 AS build
WORKDIR /src
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
# 소스가 바뀌어도 Gradle 배포판 내려받기 층은 다시 쓰도록 먼저 받는다.
RUN ./gradlew --no-daemon --version
COPY src src
# 서버 jar만 만든다. seedJar(Mock 시드)는 서버 이미지에 넣지 않는다(ADR 02 시드 실행).
# -x test: 전체 시험은 이 이미지 빌드 밖(NSU-135)에서 돈다.
RUN ./gradlew --no-daemon bootJar -x test \
    && mkdir /out \
    && find build/libs -maxdepth 1 -name '*.jar' ! -name '*-plain.jar' -exec cp {} /out/app.jar \; \
    && test -s /out/app.jar

FROM eclipse-temurin:25-jre@sha256:dfc3c9a1ed9f76349636383b3d207457dbf79738a392d6318a02a4f893931658
# 이미지를 만든 Git 커밋. 배포 스크립트가 sha-<커밋> 태그와 이 라벨을 맞춰 본다(AC1).
ARG GIT_SHA=unknown
LABEL org.opencontainers.image.source="https://github.com/nsucapstoneteam/nsu_capstone" \
      org.opencontainers.image.revision="${GIT_SHA}"
# 기반 이미지가 고정(다이제스트)이라 그 뒤에 나온 OS 보안 수정(예: libc6)은 들어오지 않고 Trivy 게이트가 막는다.
# shortcut: 빌드 때 apt 보안 갱신을 받아 같은 커밋도 날짜에 따라 이미지가 달라질 수 있다(재현성 일부 포기). 서버는 한 번 받은 sha 태그를 그대로 쓰므로
# 롤백은 영향이 없다. 기반 이미지 다이제스트를 올리면 이 줄이 필요 없는지 본다.
RUN apt-get update && apt-get upgrade -y --no-install-recommends && rm -rf /var/lib/apt/lists/*
RUN useradd --system --uid 10001 --no-create-home --shell /usr/sbin/nologin app
WORKDIR /app
COPY --from=build --chown=app:app /out/app.jar /app/app.jar
USER app
# 비밀 값은 이미지에 넣지 않고 실행할 때 환경 파일로 받는다. JVM 옵션도 넣지 않는다(L4).
# 시드는 같은 이미지로 `java -jar <시드 jar>`를 실행하므로 java와 sh를 지우지 않는다.
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
