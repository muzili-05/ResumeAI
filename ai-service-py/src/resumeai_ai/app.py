"""FastAPI 应用：内部请求头校验、统一错误格式和检索接口。"""

import hmac
import logging
import re
import time
from contextlib import asynccontextmanager
from contextvars import ContextVar

import httpx
from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from starlette.exceptions import HTTPException as StarletteHTTPException

from resumeai_ai import contract
from resumeai_ai.config import Settings
from resumeai_ai.rag.search import RagSearchService

SAFE_REQUEST_ID = re.compile(r"[A-Za-z0-9._-]{1,64}")
DEADLINE_FORMAT = re.compile(r"[+-]?\d{1,19}")
request_id_var: ContextVar[str] = ContextVar("request_id", default="-")
log = logging.getLogger(__name__)


class RequestIdLogFilter(logging.Filter):
    """把当前请求 ID 放进每条日志，和 Java 侧日志按同一个 ID 关联。"""

    def filter(self, record: logging.LogRecord) -> bool:
        """给日志记录补上 request_id 字段。"""
        record.request_id = request_id_var.get()
        return True


def create_app(settings: Settings | None = None, http: httpx.Client | None = None) -> FastAPI:
    """组装应用；参数留给测试或其他入口替换依赖，正常启动时从环境变量读取。"""
    settings = settings or Settings.from_env()
    http = http or httpx.Client()
    rag = RagSearchService(settings, http)
    _configure_logging()

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        """应用关闭时释放 HTTP 连接池。"""
        yield
        http.close()

    app = FastAPI(title="ResumeAI AI Service (Python)", lifespan=lifespan)

    @app.middleware("http")
    async def check_internal_headers(request: Request, call_next):
        """按接口文档第 3 节的顺序校验 token、请求 ID、截止时间，命中一条就返回。"""
        if not request.url.path.startswith("/internal/"):
            return await call_next(request)
        error = _header_error(request, settings.internal_token)
        if error is not None:
            return error
        request_id = request.headers[contract.REQUEST_ID_HEADER]
        token = request_id_var.set(request_id)
        try:
            response = await call_next(request)
        finally:
            request_id_var.reset(token)
        response.headers[contract.REQUEST_ID_HEADER] = request_id
        return response

    @app.exception_handler(RequestValidationError)
    async def handle_validation(_: Request, exc: RequestValidationError):
        """请求体解析或字段校验失败，统一返回 400 VALIDATION_FAILED。"""
        return contract.fail("VALIDATION_FAILED", _validation_message(exc))

    @app.exception_handler(StarletteHTTPException)
    async def handle_http_error(_: Request, exc: StarletteHTTPException):
        """框架自己抛的错误（如请求体不是 UTF-8、路径不存在）也换成约定的外层结构。"""
        if exc.status_code == 404:
            return contract.fail("RESOURCE_NOT_FOUND", "请求的资源不存在")
        if exc.status_code == 400:
            return contract.fail("VALIDATION_FAILED", "请求参数不正确")
        return contract.fail("INTERNAL_ERROR", "服务器内部错误", status=exc.status_code)

    @app.exception_handler(Exception)
    async def handle_unexpected(_: Request, exc: Exception):
        """未预料的异常只记类名，不把内部细节返回给调用方。"""
        log.error("未处理的异常：event=unhandled_error reason=%s", type(exc).__name__, exc_info=exc)
        return contract.fail("INTERNAL_ERROR", "服务器内部错误")

    @app.post(contract.BASE_PATH + "/rag/search")
    def rag_search(body: contract.RagSearchRequest) -> dict:
        """知识库检索；用普通 def，FastAPI 会放到线程池执行，阻塞的 HTTP 调用不会卡住事件循环。"""
        return contract.ok(rag.search(body.query, body.top_k))

    return app


def _header_error(request: Request, expected_token: str):
    """返回第一个不通过的请求头对应的错误响应，全部通过返回 None。"""
    supplied = request.headers.get(contract.TOKEN_HEADER, "")
    # 常量时间比较，避免按响应耗时逐位猜出 token；本方没配置 token 时一律拒绝。
    if not expected_token or not hmac.compare_digest(supplied.encode(), expected_token.encode()):
        return contract.fail("UNAUTHORIZED", "内部服务凭据无效")
    if not SAFE_REQUEST_ID.fullmatch(request.headers.get(contract.REQUEST_ID_HEADER, "")):
        return contract.fail("VALIDATION_FAILED", "请求标识无效")
    deadline = request.headers.get(contract.DEADLINE_HEADER, "")
    if not DEADLINE_FORMAT.fullmatch(deadline):
        return contract.fail("VALIDATION_FAILED", "请求截止时间无效")
    if int(deadline) <= time.time() * 1000:
        return contract.fail("UPSTREAM_SERVICE_ERROR", "请求已超过截止时间", status=408)
    return None


def _validation_message(exc: RequestValidationError) -> str:
    """把 pydantic 的第一条错误翻译成中文；调用方不解析 message，这里只为方便排查。"""
    first = exc.errors()[0]
    location = first.get("loc", ())
    if first.get("type") == "json_invalid" or location == ("body",):
        return "请求参数不正确"
    field = location[-1] if location else ""
    if field == "query":
        return "query 长度不能超过 4000" if first.get("type") == "string_too_long" else "query 不能为空"
    if field == "topK":
        return "topK 必须是 1～20 的整数"
    return "请求参数不正确"


def _configure_logging() -> None:
    """日志格式带上请求 ID；重复调用时不重复添加处理器。"""
    root = logging.getLogger("resumeai_ai")
    if root.handlers:
        return
    handler = logging.StreamHandler()
    handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s [%(request_id)s] %(name)s : %(message)s"))
    handler.addFilter(RequestIdLogFilter())
    root.addHandler(handler)
    root.setLevel(logging.INFO)
