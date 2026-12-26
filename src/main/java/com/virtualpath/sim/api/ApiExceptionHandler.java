package com.virtualpath.sim.api;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.virtualpath.sim.plc.PlcExampleNotFoundException;
import com.virtualpath.sim.plc.PlcScenarioException;
import com.virtualpath.sim.run.ComparisonRequestException;
import com.virtualpath.sim.run.EventFilterException;
import com.virtualpath.sim.run.RunNotCompletedException;
import com.virtualpath.sim.run.RunNotFoundException;
import com.virtualpath.sim.run.RunQueueFullException;
import com.virtualpath.sim.run.RunRequestException;
import com.virtualpath.sim.run.RunSeedNotFoundException;
import com.virtualpath.sim.run.RunStorageException;
import com.virtualpath.sim.run.ScenarioInvalidException;
import com.virtualpath.sim.scenario.ScenarioAlreadyExistsException;
import com.virtualpath.sim.scenario.ScenarioIdMismatchException;
import com.virtualpath.sim.scenario.ScenarioNotFoundException;
import com.virtualpath.sim.scenario.ScenarioStorageException;
import com.virtualpath.sim.snapshot.SnapshotNotFoundException;
import com.virtualpath.sim.snapshot.SnapshotRequestException;
import com.virtualpath.sim.snapshot.SnapshotStorageException;

/**
 * Translates exceptions into the uniform {@link ApiError} JSON body
 * {@code {"error": "...", "message": "...", "details": [...]}}.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ScenarioAlreadyExistsException.class)
    public ResponseEntity<ApiError> handleScenarioAlreadyExists(ScenarioAlreadyExistsException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ApiError("SCENARIO_ALREADY_EXISTS", ex.getMessage(), null));
    }

    @ExceptionHandler(ScenarioNotFoundException.class)
    public ResponseEntity<ApiError> handleScenarioNotFound(ScenarioNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("SCENARIO_NOT_FOUND", ex.getMessage(), null));
    }

    @ExceptionHandler(ScenarioIdMismatchException.class)
    public ResponseEntity<ApiError> handleScenarioIdMismatch(ScenarioIdMismatchException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiError("SCENARIO_ID_MISMATCH", ex.getMessage(), null));
    }

    @ExceptionHandler(ScenarioStorageException.class)
    public ResponseEntity<ApiError> handleScenarioStorage(ScenarioStorageException ex) {
        log.error("Scenario storage failure", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ApiError("SCENARIO_STORAGE_ERROR", "The scenario could not be persisted.", null));
    }

    @ExceptionHandler(ScenarioInvalidException.class)
    public ResponseEntity<ApiError> handleScenarioInvalid(ScenarioInvalidException ex) {
        ApiError error = new ApiError(
                "SCENARIO_INVALID",
                ex.getMessage(),
                ex.errorDetails(),
                ex.getValidationResult());
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(error);
    }

    @ExceptionHandler(RunNotFoundException.class)
    public ResponseEntity<ApiError> handleRunNotFound(RunNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("RUN_NOT_FOUND", ex.getMessage(), null));
    }

    @ExceptionHandler(RunSeedNotFoundException.class)
    public ResponseEntity<ApiError> handleRunSeedNotFound(RunSeedNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("RUN_SEED_NOT_FOUND", ex.getMessage(), null));
    }

    @ExceptionHandler(RunRequestException.class)
    public ResponseEntity<ApiError> handleRunRequest(RunRequestException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiError("INVALID_RUN_REQUEST", ex.getMessage(), null));
    }

    @ExceptionHandler(EventFilterException.class)
    public ResponseEntity<ApiError> handleEventFilter(EventFilterException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiError("INVALID_EVENT_FILTER", ex.getMessage(), null));
    }

    @ExceptionHandler(RunNotCompletedException.class)
    public ResponseEntity<ApiError> handleRunNotCompleted(RunNotCompletedException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ApiError("RUN_NOT_COMPLETED", ex.getMessage(), null));
    }

    @ExceptionHandler(RunQueueFullException.class)
    public ResponseEntity<ApiError> handleRunQueueFull(RunQueueFullException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ApiError("RUN_QUEUE_FULL", ex.getMessage(), null));
    }

    @ExceptionHandler(RunStorageException.class)
    public ResponseEntity<ApiError> handleRunStorage(RunStorageException ex) {
        log.error("Simulation run storage failure", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ApiError("RUN_STORAGE_ERROR", "The simulation run could not be persisted.", null));
    }

    @ExceptionHandler(ComparisonRequestException.class)
    public ResponseEntity<ApiError> handleComparisonRequest(ComparisonRequestException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiError("INVALID_COMPARISON_REQUEST", ex.getMessage(), null));
    }

    @ExceptionHandler(SnapshotNotFoundException.class)
    public ResponseEntity<ApiError> handleSnapshotNotFound(SnapshotNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("SNAPSHOT_NOT_FOUND", ex.getMessage(), null));
    }

    @ExceptionHandler(SnapshotRequestException.class)
    public ResponseEntity<ApiError> handleSnapshotRequest(SnapshotRequestException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiError("INVALID_SNAPSHOT_REQUEST", ex.getMessage(), null));
    }

    @ExceptionHandler(SnapshotStorageException.class)
    public ResponseEntity<ApiError> handleSnapshotStorage(SnapshotStorageException ex) {
        log.error("Snapshot storage failure", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ApiError("SNAPSHOT_STORAGE_ERROR", "The snapshot could not be persisted.", null));
    }

    @ExceptionHandler(PlcScenarioException.class)
    public ResponseEntity<ApiError> handlePlcScenario(PlcScenarioException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiError("INVALID_PLC_SCENARIO", ex.getMessage(), ex.details()));
    }

    @ExceptionHandler(PlcExampleNotFoundException.class)
    public ResponseEntity<ApiError> handlePlcExampleNotFound(PlcExampleNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("PLC_EXAMPLE_NOT_FOUND", ex.getMessage(), null));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception ex) {
        log.error("Unhandled exception while serving request", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ApiError("INTERNAL_ERROR", "Unexpected server error.", null));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        List<String> details = new ArrayList<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            details.add(fieldError.getField() + ": " + fieldError.getDefaultMessage());
        }
        for (ObjectError objectError : ex.getBindingResult().getGlobalErrors()) {
            details.add(objectError.getObjectName() + ": " + objectError.getDefaultMessage());
        }
        List<String> sortedDetails = details.stream().distinct().sorted().toList();
        ApiError error = new ApiError(
                "VALIDATION_FAILED",
                "Request payload violates the schema constraints.",
                sortedDetails);
        return new ResponseEntity<>(error, headers, HttpStatus.BAD_REQUEST);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        ApiError error = new ApiError("MALFORMED_JSON", describeUnreadable(ex), null);
        return new ResponseEntity<>(error, headers, HttpStatus.BAD_REQUEST);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex,
            Object body,
            HttpHeaders headers,
            HttpStatusCode statusCode,
            WebRequest request) {
        String message;
        if (ex instanceof NoResourceFoundException) {
            message = "No endpoint found for this request.";
        } else if (ex.getMessage() != null && !ex.getMessage().isBlank()) {
            message = ex.getMessage();
        } else {
            message = "Request failed with status " + statusCode.value() + ".";
        }
        ApiError error = new ApiError(errorCode(statusCode), message, null);
        return new ResponseEntity<>(error, headers, statusCode);
    }

    private static String errorCode(HttpStatusCode statusCode) {
        int value = statusCode.value();
        return switch (value) {
            case 400 -> "BAD_REQUEST";
            case 404 -> "NOT_FOUND";
            case 405 -> "METHOD_NOT_ALLOWED";
            case 406 -> "NOT_ACCEPTABLE";
            case 415 -> "UNSUPPORTED_MEDIA_TYPE";
            default -> {
                HttpStatus resolved = HttpStatus.resolve(value);
                yield resolved != null ? resolved.name() : "HTTP_" + value;
            }
        };
    }

    private static String describeUnreadable(HttpMessageNotReadableException ex) {
        for (Throwable current = ex; current != null; current = current.getCause()) {
            if (current instanceof UnrecognizedPropertyException unrecognized) {
                String path = formatPath(unrecognized.getPath());
                return "Unknown property '" + unrecognized.getPropertyName() + "'"
                        + (path.isEmpty() ? "" : " at '" + path + "'") + ".";
            }
        }
        Throwable cause = ex.getMostSpecificCause();
        if (cause != null && cause != ex) {
            String detail = firstLine(cause.getMessage());
            if (detail != null) {
                return "Malformed request body: " + detail;
            }
        }
        return "Request body is missing or is not valid JSON.";
    }

    /**
     * Renders the parent path of a Jackson mapping reference list. The last reference points at
     * the offending property itself and is omitted so that the message reads
     * {@code Unknown property 'extra' at 'zones[0].lines[0].stations[0]'.}
     */
    private static String formatPath(List<JsonMappingException.Reference> references) {
        int limit = references.size() > 1 ? references.size() - 1 : 0;
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < limit; i++) {
            JsonMappingException.Reference reference = references.get(i);
            if (reference.getFieldName() != null) {
                if (builder.length() > 0) {
                    builder.append('.');
                }
                builder.append(reference.getFieldName());
            } else if (reference.getIndex() >= 0) {
                builder.append('[').append(reference.getIndex()).append(']');
            }
        }
        return builder.toString();
    }

    private static String firstLine(String message) {
        if (message == null) {
            return null;
        }
        int newline = message.indexOf('\n');
        String line = (newline >= 0 ? message.substring(0, newline) : message).trim();
        if (line.isEmpty()) {
            return null;
        }
        return line.length() <= 500 ? line : line.substring(0, 500) + "...";
    }
}
