# Build stage: compile a static binary.
FROM golang:1.22-alpine AS build
WORKDIR /src
COPY . .
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/products-api ./cmd/products-api

# Runtime stage: minimal image, no shell, non-root user.
FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=build /out/products-api /products-api
EXPOSE 8081
USER nonroot:nonroot
ENTRYPOINT ["/products-api"]
