FROM eclipse-temurin:17-jre-jammy

# 논리 삭제·담당 부모·조건 버전을 함께 이해하는 이미지에만 선언한다.
LABEL com.oogachaka.mission-schema="mission-policy-v1"

WORKDIR /app

COPY build/libs/oogachaka-0.0.1-SNAPSHOT.jar app.jar

# 상품 사진 볼륨이 처음 붙을 때 이 폴더의 소유자를 물려받아 앱 사용자가 쓸 수 있다.
RUN mkdir -p /app/data/market-images && chown -R 10001:10001 /app/data

USER 10001:10001

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
