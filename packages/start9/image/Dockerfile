# Context is the Plop repo root (see startos/manifest dockerBuild.workdir).
FROM node:22-bookworm-slim AS web
WORKDIR /src/web
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
RUN npm run build

FROM rust:1-bookworm AS server
WORKDIR /src/server
COPY server/Cargo.toml server/Cargo.lock ./
COPY server/src ./src
RUN cargo build --release --locked

FROM debian:bookworm-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates tzdata \
 && rm -rf /var/lib/apt/lists/*
COPY --from=server /src/server/target/release/plop /usr/local/bin/plop
COPY packages/start9/image/entrypoint.sh /usr/local/bin/plop-run
RUN chmod 755 /usr/local/bin/plop /usr/local/bin/plop-run
COPY --from=web /src/web/dist /srv/dist
RUN chmod -R a+rX /srv/dist
ENV PLOP_DATA=/data/server \
    PLOP_LISTEN=0.0.0.0:3000 \
    PLOP_WEB_ROOT=/srv/dist
EXPOSE 3000
ENTRYPOINT ["/usr/local/bin/plop-run"]
CMD ["serve"]
