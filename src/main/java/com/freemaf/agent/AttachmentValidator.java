
package com.freemaf.agent;

import java.io.File;

import java.util.List;

public final class AttachmentValidator {

    public record Limits(int maxFiles, long maxSizeBytes) {}

    private AttachmentValidator() {}

    public static ValidationResult validate(List<File> files, Limits limits) {

        if (files == null || files.isEmpty()) return ValidationResult.ok();

        if (files.size() > limits.maxFiles()) {

            return ValidationResult.error("Too many files: " + files.size() + " (max " + limits.maxFiles() + ")");

        }

        for (File f : files) {

            if (f == null) return ValidationResult.error("Null file in list");

            if (!f.exists()) return ValidationResult.error("File does not exist: " + f.getAbsolutePath());

            if (!f.isFile()) return ValidationResult.error("Not a regular file: " + f.getAbsolutePath());

            long size = f.length();

            if (size > limits.maxSizeBytes()) {

                return ValidationResult.error("File too large: " + f.getName() + " (" + size + " bytes, max " + limits.maxSizeBytes() + ")");

            }

        }

        return ValidationResult.ok();

    }

    public record ValidationResult(boolean valid, String error) {

        public static ValidationResult ok() { return new ValidationResult(true, ""); }

        public static ValidationResult error(String msg) { return new ValidationResult(false, msg); }

    }

}
