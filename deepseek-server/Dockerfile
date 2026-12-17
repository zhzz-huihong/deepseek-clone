# ---- Stage 1: Build Spring Boot Fat JAR ----
ARG MAVEN_BASE_IMAGE=crpi-6982dtmmaybt2sft.cn-shanghai.personal.cr.aliyuncs.com/renh/maven-jdk17:3.9
ARG JRE_BASE_IMAGE=crpi-6982dtmmaybt2sft.cn-shanghai.personal.cr.aliyuncs.com/renh/eclipse-temurin:17-jre-jammy

FROM ${MAVEN_BASE_IMAGE} AS builder
WORKDIR /build

# 先仅复制 pom.xml 与阿里云镜像配置，充分利用 Docker 依赖层缓存
COPY pom.xml settings.docker.xml ./
RUN mvn -B -q -s settings.docker.xml dependency:go-offline

COPY src ./src
RUN mvn -B -q -s settings.docker.xml -DskipTests clean package

# ---- Stage 2: Runtime JRE 17 ----
FROM ${JRE_BASE_IMAGE}
WORKDIR /app

# 确保时区与字体基础支持（滑动验证码 Java2D 绘图）
ENV TZ=Asia/Shanghai
ENV JAVA_OPTS="-Xms384m -Xmx768m -XX:MaxMetaspaceSize=256m -Djava.awt.headless=true"

RUN ln -snf /usr/share/zoneinfo/$TZ /etc/localtime && echo $TZ > /etc/timezone \
    && mkdir -p /app/uploads/knowledge

COPY --from=builder /build/target/*-SNAPSHOT.jar /app/app.jar

EXPOSE 10080

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
