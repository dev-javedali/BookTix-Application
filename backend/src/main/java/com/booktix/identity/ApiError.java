package com.booktix.identity;

import java.util.List;

public record ApiError(boolean success, String message, List<String> errors) {
}
