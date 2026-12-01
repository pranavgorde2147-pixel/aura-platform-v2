FROM debian:bookworm-slim AS builder
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get -o Acquire::ForceIPv4=true update && apt-get -o Acquire::ForceIPv4=true install -y --no-install-recommends \
    build-essential cmake g++ git ca-certificates pkg-config \
    libsqlite3-dev libcurl4-openssl-dev libssl-dev libpq-dev \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /src
COPY . .
RUN cmake -B build -DCMAKE_BUILD_TYPE=Release -DAURA_BUILD_TESTS=OFF \
    && cmake --build build --target aura_server3 -j2

FROM debian:bookworm-slim
RUN apt-get -o Acquire::ForceIPv4=true update && apt-get -o Acquire::ForceIPv4=true install -y --no-install-recommends \
    libsqlite3-0 libcurl4 libssl3 ca-certificates \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=builder /src/build/server-3/aura_server3 /app/aura_server3
ENV SERVER_3_PORT=8003
ENV AURA_DATA_ROOT=/var/aura/data
RUN mkdir -p /var/aura/data/brains
EXPOSE 8003
CMD ["/app/aura_server3"]
