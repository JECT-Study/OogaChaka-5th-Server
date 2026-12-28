FROM eclipse-temurin:17-jre-jammy

LABEL com.ject.oogachaka.account-policy="withdrawal-v1"

WORKDIR /app

COPY build/libs/oogachaka-0.0.1-SNAPSHOT.jar app.jar

# 상품 사진 볼륨이 처음 붙을 때 이 폴더의 소유자를 물려받아 앱 사용자가 쓸 수 있다.
RUN mkdir -p /app/data/market-images && chown -R 10001:10001 /app/data

USER 10001:10001

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
