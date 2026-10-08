package com.resumeai.common.exception;

import com.resumeai.common.api.ApiResponse;
import com.resumeai.common.api.ErrorCode;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.MethodValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void shouldReturnConflictForDuplicateUsername() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleBusinessException(
                new BusinessException(ErrorCode.USERNAME_ALREADY_EXISTS)
        );

        assertError(response, HttpStatus.CONFLICT, ErrorCode.USERNAME_ALREADY_EXISTS);
    }

    @Test
    void shouldReturnUnauthorizedForInvalidCredentials() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleBusinessException(
                new BusinessException(ErrorCode.INVALID_CREDENTIALS)
        );

        assertError(response, HttpStatus.UNAUTHORIZED, ErrorCode.INVALID_CREDENTIALS);
    }

    @Test
    void shouldReturnNotFoundForMissingResource() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleBusinessException(
                new BusinessException(ErrorCode.RESOURCE_NOT_FOUND)
        );

        assertError(response, HttpStatus.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void shouldReturnBadRequestAndStableCodeForValidationFailure() {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "request");
        bindingResult.addError(new FieldError("request", "username", "用户名不能为空"));
        BindException exception = new BindException(bindingResult);

        ResponseEntity<ApiResponse<Void>> response = handler.handleBindException(exception);

        assertError(response, HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("用户名不能为空");
    }

    @Test
    void shouldReturnBadRequestForMalformedJson() {
        assertValidationFailure(new HttpMessageNotReadableException(
                "malformed json",
                new MockHttpInputMessage(new byte[0])
        ));
    }

    @Test
    void shouldReturnBadRequestForEnumTypeMismatch() {
        assertValidationFailure(new MethodArgumentTypeMismatchException(
                "UNKNOWN",
                TestStatus.class,
                "status",
                null,
                new IllegalArgumentException("unknown status")
        ));
    }

    @Test
    void shouldReturnBadRequestForMissingRequestValueOrMultipartPart() {
        List<Exception> exceptions = List.of(
                new ServletRequestBindingException("missing query parameter"),
                new MissingServletRequestPartException("file")
        );

        exceptions.forEach(this::assertValidationFailure);
    }

    @Test
    void shouldReturnBadRequestForMethodOrConstraintValidation() {
        MethodValidationResult validationResult = mock(MethodValidationResult.class);
        when(validationResult.isForReturnValue()).thenReturn(false);

        List<Exception> exceptions = List.of(
                new HandlerMethodValidationException(validationResult),
                new ConstraintViolationException("constraint violation", null)
        );

        exceptions.forEach(this::assertValidationFailure);
    }

    @Test
    void shouldReturnPayloadTooLargeForOversizedUpload() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleUploadSizeException();

        assertError(response, HttpStatus.PAYLOAD_TOO_LARGE, ErrorCode.FILE_TOO_LARGE);
    }

    @Test
    void shouldResolveValidationHandlersWithoutAmbiguity() {
        ExceptionHandlerMethodResolver resolver =
                new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class);

        assertThat(resolver.resolveMethodByExceptionType(MethodArgumentNotValidException.class))
                .isNotNull()
                .extracting(method -> method.getName())
                .isEqualTo("handleBindException");
        assertThat(resolver.resolveMethodByExceptionType(MissingServletRequestPartException.class))
                .isNotNull()
                .extracting(method -> method.getName())
                .isEqualTo("handleInvalidRequest");
        assertThat(resolver.resolveMethodByExceptionType(MethodArgumentTypeMismatchException.class))
                .isNotNull()
                .extracting(method -> method.getName())
                .isEqualTo("handleInvalidRequest");
    }

    @Test
    void shouldHideUnexpectedExceptionDetails() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");

        ResponseEntity<ApiResponse<Void>> response = handler.handleException(
                new IllegalStateException("database password must not leak"),
                request
        );

        assertError(response, HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).doesNotContain("database password");
    }

    private void assertError(
            ResponseEntity<ApiResponse<Void>> response,
            HttpStatus expectedStatus,
            ErrorCode expectedCode
    ) {
        assertThat(response.getStatusCode()).isEqualTo(expectedStatus);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().success()).isFalse();
        assertThat(response.getBody().data()).isNull();
        assertThat(response.getBody().code()).isEqualTo(expectedCode.name());
    }

    private void assertValidationFailure(Exception exception) {
        ResponseEntity<ApiResponse<Void>> response = handler.handleInvalidRequest(exception);
        assertError(response, HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED);
    }

    private enum TestStatus {
        ACTIVE
    }
}
