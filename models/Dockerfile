FROM python:3.13.5-slim
COPY --from=ghcr.io/astral-sh/uv:0.14.0 /uv /uvx /bin/
WORKDIR /opt/auronix-fraud
COPY pyproject.toml uv.lock README.md ./
COPY src ./src
RUN uv sync --frozen --no-dev --no-install-project
ENV PATH="/opt/auronix-fraud/.venv/bin:$PATH"
RUN uv sync --frozen --no-dev
ENTRYPOINT ["auronix-fraud"]
