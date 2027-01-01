FROM python:3.13-slim
RUN useradd --uid 10001 --no-create-home tbot && mkdir /data && chown tbot /data
WORKDIR /app
COPY server.py .
COPY web web
RUN chmod -R a+rX /app
USER tbot
VOLUME /data
HEALTHCHECK --interval=60s --timeout=5s CMD python -c "import urllib.request as u;u.urlopen('http://127.0.0.1:3090/health',timeout=4)"
CMD ["python", "server.py"]
