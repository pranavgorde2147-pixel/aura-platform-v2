FROM debian:bookworm-slim AS builder
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get -o Acquire::ForceIPv4=true update && apt-get -o Acquire::ForceIPv4=true install -y --no-install-recommends \
    build-essential cmake g++ git ca-certificates pkg-config \
    libsqlite3-dev libcurl4-openssl-dev libssl-dev libpq-dev \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /src
COPY . .
RUN cmake -B build -DCMAKE_BUILD_TYPE=Release -DAURA_BUILD_TESTS=OFF \
    && cmake --build build --target aura_server2 -j2

FROM debian:bookworm-slim
RUN apt-get -o Acquire::ForceIPv4=true update && apt-get -o Acquire::ForceIPv4=true install -y --no-install-recommends \
    libcurl4 libssl3 ca-certificates \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=builder /src/build/server-2/aura_server2 /app/aura_server2
ENV SERVER_2_PORT=8002
EXPOSE 8002
CMD ["/app/aura_server2"]
