FROM debian:bookworm-slim AS builder
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get -o Acquire::ForceIPv4=true update && apt-get -o Acquire::ForceIPv4=true install -y --no-install-recommends \
    build-essential cmake g++ git ca-certificates pkg-config \
    libsqlite3-dev libcurl4-openssl-dev libssl-dev libpq-dev \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /src
COPY . .
RUN cmake -B build -DCMAKE_BUILD_TYPE=Release -DAURA_BUILD_TESTS=OFF \
    && cmake --build build --target aura_server1 -j2

FROM debian:bookworm-slim
RUN apt-get -o Acquire::ForceIPv4=true update && apt-get -o Acquire::ForceIPv4=true install -y --no-install-recommends \
    libpq5 libsqlite3-0 libcurl4 libssl3 ca-certificates python3 poppler-utils \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=builder /src/build/server-1/aura_server1 /app/aura_server1
COPY --from=builder /src/frontend /app/frontend
ENV PORT=10000
ENV FRONTEND_DIR=/app/frontend
EXPOSE 10000
CMD ["/app/aura_server1"]
