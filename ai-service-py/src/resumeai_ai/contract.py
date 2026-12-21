"""接口约定：请求体、统一响应结构和错误码，对应 docs/contracts/rag-search-v1.md。"""

from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field, field_validator

BASE_PATH = "/internal/v1"
TOKEN_HEADER = "X-Internal-Service-Token"
REQUEST_ID_HEADER = "X-Request-Id"
DEADLINE_HEADER = "X-Request-Deadline-Epoch-Ms"

# 错误码对应的 HTTP 状态，取值与 Java 的 ErrorCode 枚举一致。
ERROR_STATUS = {
    "VALIDATION_FAILED": 400,
    "UNAUTHORIZED": 401,
    "RESOURCE_NOT_FOUND": 404,
    "UPSTREAM_SERVICE_ERROR": 502,
    "INTERNAL_ERROR": 500,
}


class RagSearchRequest(BaseModel):
    """检索请求体；JSON 字段名是 camelCase，未知字段忽略。"""

    query: str = Field(max_length=4000)
    # Python 里用 top_k 命名，JSON 里只认 topK；传 top_k 会被当作未知字段忽略。
    top_k: int | None = Field(default=None, ge=1, le=20, alias="topK")

    @field_validator("query")
    @classmethod
    def not_blank(cls, value: str) -> str:
        """去掉首尾空白后不能为空，与 Java 的 @NotBlank 一致。"""
        if not value.strip():
            raise ValueError("query 不能为空")
        return value


def ok(data: object) -> dict:
    """成功响应的外层结构。"""
    return {"success": True, "data": data, "code": "SUCCESS", "message": "操作成功"}


def fail(code: str, message: str, status: int | None = None) -> JSONResponse:
    """失败响应；status 不传时按错误码取默认 HTTP 状态。"""
    return JSONResponse(
        status_code=status or ERROR_STATUS[code],
        content={"success": False, "data": None, "code": code, "message": message},
    )
