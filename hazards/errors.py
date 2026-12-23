"""Doğrulama hatalarının güvenli JSON yanıtı.

FastAPI'nin varsayılan 422 yanıtı hatalı girdiyi ("input") geri döndürür. İstemci NaN veya
Infinity gönderirse bu değer JSON'a çevrilemez ve sunucu 422 yerine 500 hatası verir.
Burada aynı yanıt üretilir, sadece sonlu olmayan sayılar metne çevrilir.
"""

import math

from fastapi import FastAPI, Request
from fastapi.encoders import jsonable_encoder
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse


def _finite_only(value):
    if isinstance(value, float) and not math.isfinite(value):
        return str(value)  # "nan", "inf"
    if isinstance(value, dict):
        return {k: _finite_only(v) for k, v in value.items()}
    if isinstance(value, (list, tuple)):
        return [_finite_only(v) for v in value]
    return value


async def _validation_error_handler(_request: Request, exc: RequestValidationError) -> JSONResponse:
    return JSONResponse(status_code=422, content={"detail": _finite_only(jsonable_encoder(exc.errors()))})


def register_error_handlers(app: FastAPI) -> None:
    app.add_exception_handler(RequestValidationError, _validation_error_handler)
