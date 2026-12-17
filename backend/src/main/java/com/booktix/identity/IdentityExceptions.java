package com.booktix.identity;

class DuplicateEmailException extends RuntimeException {
}

class InvalidPasswordException extends RuntimeException {
}

class IncorrectCurrentPasswordException extends RuntimeException {
}

class InvalidCredentialsException extends RuntimeException {
}

class InvalidSecondFactorException extends RuntimeException {
}

class AdminAuthenticatorNotConfiguredException extends RuntimeException {
}

class PendingAdminLoginException extends RuntimeException {
}
