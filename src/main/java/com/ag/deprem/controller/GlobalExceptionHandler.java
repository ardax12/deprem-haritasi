package com.ag.deprem.controller;

import com.ag.deprem.service.AfadApiClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.net.URI;
import java.util.NoSuchElementException;
import java.util.UUID;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException e) {
        log.warn("Bad request parameter: {}", e.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
        problem.setTitle("Geçersiz Parametre");
        problem.setType(URI.create("urn:deprem:bad-request"));
        return problem;
    }

    @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class)
    public ProblemDetail handleValidationException(org.springframework.web.bind.MethodArgumentNotValidException e) {
        String detail = e.getBindingResult().getFieldErrors().stream()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .reduce((a, b) -> a + "; " + b)
                .orElse("Doğrulama hatası");
        log.warn("Validation failure: {}", detail);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setTitle("Geçersiz Veri Girişi");
        problem.setType(URI.create("urn:deprem:bad-request-validation"));
        return problem;
    }

    @ExceptionHandler(IllegalStateException.class)
    public ProblemDetail handleIllegalState(IllegalStateException e) {
        log.warn("Illegal state conflict: {}", e.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
        problem.setTitle("İşlem Reddedildi");
        problem.setType(URI.create("urn:deprem:conflict"));
        return problem;
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        String detail = String.format("'%s' parametresi için geçersiz değer: '%s'", e.getName(), e.getValue());
        log.warn("Parameter type mismatch: {}", detail);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setTitle("Parametre Tipi Uyuşmazlığı");
        problem.setType(URI.create("urn:deprem:bad-request-type"));
        return problem;
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ProblemDetail handleMissingParam(MissingServletRequestParameterException e) {
        String detail = String.format("Zorunlu parametre eksik: '%s'", e.getParameterName());
        log.warn("Missing parameter: {}", detail);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setTitle("Eksik Parametre");
        problem.setType(URI.create("urn:deprem:missing-parameter"));
        return problem;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleNotReadable(HttpMessageNotReadableException e) {
        log.warn("Malformed HTTP request body: {}", e.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "İstek gövdesi okunamadı veya biçimi hatalı.");
        problem.setTitle("Hatalı İstek Gövdesi");
        problem.setType(URI.create("urn:deprem:bad-request-body"));
        return problem;
    }

    @ExceptionHandler(SecurityException.class)
    public ProblemDetail handleSecurityException(SecurityException e) {
        log.warn("Security violation: {}", e.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, e.getMessage());
        problem.setTitle("Erişim Engellendi");
        problem.setType(URI.create("urn:deprem:forbidden"));
        return problem;
    }

    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ProblemDetail handleDataIntegrityViolation(org.springframework.dao.DataIntegrityViolationException e) {
        log.warn("Data integrity violation: {}", e.getMostSpecificCause().getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT,
                "Bu kayıt zaten mevcut veya veri bütünlüğü kuralıyla çakışıyor."
        );
        problem.setTitle("Kayıt Çakışması");
        problem.setType(URI.create("urn:deprem:conflict"));
        return problem;
    }

    @ExceptionHandler(com.ag.deprem.service.FeltReportRateLimiter.RateLimitExceededException.class)
    public ResponseEntity<ProblemDetail> handleRateLimitExceeded(
            com.ag.deprem.service.FeltReportRateLimiter.RateLimitExceededException e) {
        log.warn("Rate limit exceeded: {}", e.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, e.getMessage());
        problem.setTitle("Çok Fazla İstek");
        problem.setType(URI.create("urn:deprem:rate-limit-exceeded"));
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.getRetryAfterSeconds()))
                .body(problem);
    }

    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    public ProblemDetail handleMethodNotSupported(org.springframework.web.HttpRequestMethodNotSupportedException e) {
        log.warn("HTTP method not supported: {}", e.getMethod());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.METHOD_NOT_ALLOWED,
                "Bu uç nokta için '" + e.getMethod() + "' yöntemi desteklenmiyor."
        );
        problem.setTitle("Desteklenmeyen HTTP Yöntemi");
        problem.setType(URI.create("urn:deprem:method-not-allowed"));
        return problem;
    }

    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
    public ProblemDetail handleMediaTypeNotSupported(org.springframework.web.HttpMediaTypeNotSupportedException e) {
        log.warn("Unsupported media type: {}", e.getContentType());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "Desteklenmeyen içerik türü: " + e.getContentType()
        );
        problem.setTitle("Desteklenmeyen İçerik Türü");
        problem.setType(URI.create("urn:deprem:unsupported-media-type"));
        return problem;
    }

    @ExceptionHandler(org.springframework.web.bind.MissingPathVariableException.class)
    public ProblemDetail handleMissingPathVariable(org.springframework.web.bind.MissingPathVariableException e) {
        log.warn("Missing path variable: {}", e.getVariableName());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Zorunlu yol parametresi eksik: '" + e.getVariableName() + "'"
        );
        problem.setTitle("Eksik Parametre");
        problem.setType(URI.create("urn:deprem:missing-parameter"));
        return problem;
    }

    @ExceptionHandler(AfadApiClient.AfadApiException.class)
    public ProblemDetail handleAfadOutage(AfadApiClient.AfadApiException e) {
        log.error("AFAD service outage: {}", e.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "AFAD veri kaynağına şu anda ulaşılamıyor. Lütfen daha sonra tekrar deneyin.");
        problem.setTitle("Kaynak Servis Kesintisi");
        problem.setType(URI.create("urn:deprem:upstream-outage"));
        return problem;
    }

    @ExceptionHandler(com.ag.deprem.service.KoeriApiClient.KoeriApiException.class)
    public ProblemDetail handleKoeriOutage(com.ag.deprem.service.KoeriApiClient.KoeriApiException e) {
        log.error("KOERI service outage: {}", e.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Kandilli Rasathanesi (KOERI) veri kaynağına şu anda ulaşılamıyor. Lütfen daha sonra tekrar deneyin.");
        problem.setTitle("Kaynak Servis Kesintisi");
        problem.setType(URI.create("urn:deprem:upstream-outage"));
        return problem;
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<?> handleNotFound(NoSuchElementException e,
                                            jakarta.servlet.http.HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        String uri = request.getRequestURI();
        if (uri != null && !uri.startsWith("/api/") && accept != null && accept.contains("text/html")) {
            try {
                org.springframework.core.io.ClassPathResource resource =
                        new org.springframework.core.io.ClassPathResource("static/404.html");
                if (resource.exists()) {
                    byte[] bytes = resource.getInputStream().readAllBytes();
                    return ResponseEntity.status(HttpStatus.NOT_FOUND)
                            .header(HttpHeaders.CONTENT_TYPE, "text/html; charset=UTF-8")
                            .header("Content-Language", "tr")
                            .body(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                }
            } catch (Exception ex) {
                log.warn("Failed to load static/404.html: {}", ex.getMessage());
            }
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
        problem.setTitle("Kayıt Bulunamadı");
        problem.setType(URI.create("urn:deprem:not-found"));
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem);
    }

    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<?> handleNoResourceFound(org.springframework.web.servlet.resource.NoResourceFoundException e,
                                                    jakarta.servlet.http.HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        String uri = request.getRequestURI();
        if (uri != null && !uri.startsWith("/api/") && accept != null && accept.contains("text/html")) {
            try {
                org.springframework.core.io.ClassPathResource resource =
                        new org.springframework.core.io.ClassPathResource("static/404.html");
                if (resource.exists()) {
                    byte[] bytes = resource.getInputStream().readAllBytes();
                    return ResponseEntity.status(HttpStatus.NOT_FOUND)
                            .header(HttpHeaders.CONTENT_TYPE, "text/html; charset=UTF-8")
                            .header("Content-Language", "tr")
                            .body(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                }
            } catch (Exception ex) {
                log.warn("Failed to load static/404.html: {}", ex.getMessage());
            }
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "İstenen kaynak bulunamadı: " + e.getResourcePath());
        problem.setTitle("Kaynak Bulunamadı");
        problem.setType(URI.create("urn:deprem:not-found"));
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem);
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleGenericException(Exception e) {
        String errorId = UUID.randomUUID().toString();
        log.error("Unhandled error [correlationId={}]: {}", errorId, e.getMessage(), e);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Beklenmeyen bir sunucu hatası oluştu. Takip kodu: " + errorId
        );
        problem.setTitle("Sunucu Hatası");
        problem.setType(URI.create("urn:deprem:internal-error"));
        problem.setProperty("correlationId", errorId);
        return problem;
    }
}
