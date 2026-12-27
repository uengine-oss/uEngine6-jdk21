package org.uengine.five.deploy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 규칙 정의 배포 스테이징.
 * <pre>
 * definitions/businessRules/{id}.rule
 * definitions/businessRules/{id}/versions/{version}.rule
 * deploy-request|deploy-apply/businessRules/{id}.rule
 * deploy-request|deploy-apply/businessRules/{id}/versions/{version}.rule
 * </pre>
 */
public final class BusinessRuleDeployFiles {

    public static final String ROOT_BUSINESS_RULES = "businessRules";

    private BusinessRuleDeployFiles() {
    }

    public static boolean isRuleDefinitionPath(String definitionPath) {
        if (definitionPath == null || definitionPath.isBlank()) {
            return false;
        }
        String raw = trimSlashes(definitionPath.trim().replace("\\", "/"));
        if (raw.startsWith(VersionedBpmnFiles.ROOT_DEFINITIONS + "/")) {
            raw = raw.substring(VersionedBpmnFiles.ROOT_DEFINITIONS.length() + 1);
        }
        if (raw.startsWith(VersionedBpmnFiles.ROOT_DEPLOY_REQUEST + "/")) {
            raw = raw.substring(VersionedBpmnFiles.ROOT_DEPLOY_REQUEST.length() + 1);
        }
        if (raw.startsWith(VersionedBpmnFiles.ROOT_DEPLOY_APPLY + "/")) {
            raw = raw.substring(VersionedBpmnFiles.ROOT_DEPLOY_APPLY.length() + 1);
        }
        return raw.equals(ROOT_BUSINESS_RULES)
                || raw.startsWith(ROOT_BUSINESS_RULES + "/")
                || raw.toLowerCase().endsWith(".rule");
    }

    /**
     * {@code businessRules/{id}.rule} 형태로 정규화.
     */
    public static String normalizeRuleDefinitionPath(String definitionPath) {
        if (definitionPath == null) {
            return "";
        }
        String normalized = trimSlashes(definitionPath.trim().replace("\\", "/"));
        if (normalized.startsWith(VersionedBpmnFiles.ROOT_DEFINITIONS + "/")) {
            normalized = normalized.substring(VersionedBpmnFiles.ROOT_DEFINITIONS.length() + 1);
        } else if (normalized.startsWith(VersionedBpmnFiles.ROOT_DEPLOY_REQUEST + "/")) {
            normalized = normalized.substring(VersionedBpmnFiles.ROOT_DEPLOY_REQUEST.length() + 1);
        } else if (normalized.startsWith(VersionedBpmnFiles.ROOT_DEPLOY_APPLY + "/")) {
            normalized = normalized.substring(VersionedBpmnFiles.ROOT_DEPLOY_APPLY.length() + 1);
        } else if (normalized.startsWith(VersionedBpmnFiles.ROOT_ARCHIVE + "/")) {
            normalized = normalized.substring(VersionedBpmnFiles.ROOT_ARCHIVE.length() + 1);
        }

        if (!normalized.startsWith(ROOT_BUSINESS_RULES + "/") && !normalized.equals(ROOT_BUSINESS_RULES)) {
            if (!normalized.contains("/")) {
                normalized = ROOT_BUSINESS_RULES + "/" + normalized;
            }
        }

        if (normalized.startsWith(ROOT_BUSINESS_RULES + "/")) {
            String rest = normalized.substring((ROOT_BUSINESS_RULES + "/").length());
            int versionsIdx = rest.indexOf("/versions/");
            if (versionsIdx > 0) {
                rest = rest.substring(0, versionsIdx);
            } else if (rest.endsWith("/versions")) {
                rest = rest.substring(0, rest.length() - "/versions".length());
            }
            rest = trimSlashes(rest);
            if (rest.toLowerCase().endsWith(".bpmn")) {
                rest = rest.substring(0, rest.length() - ".bpmn".length()) + ".rule";
            }
            if (!rest.isEmpty() && !rest.contains("/") && !rest.contains(".")) {
                rest = rest + ".rule";
            }
            if (!rest.toLowerCase().endsWith(".rule") && !rest.contains("/")) {
                rest = rest + ".rule";
            }
            normalized = ROOT_BUSINESS_RULES + "/" + rest;
        }
        return normalized;
    }

    public static String ruleIdFromDefinitionPath(String definitionPath) {
        String normalized = normalizeRuleDefinitionPath(definitionPath);
        String rest = normalized.startsWith(ROOT_BUSINESS_RULES + "/")
                ? normalized.substring((ROOT_BUSINESS_RULES + "/").length())
                : normalized;
        if (rest.toLowerCase().endsWith(".rule")) {
            rest = rest.substring(0, rest.length() - ".rule".length());
        }
        int slash = rest.indexOf('/');
        if (slash >= 0) {
            rest = rest.substring(0, slash);
        }
        return rest;
    }

    public static Path currentRuleFile(String basePath, String root, String ruleId) {
        return VersionedBpmnFiles.rootDir(basePath, root)
                .resolve(ROOT_BUSINESS_RULES)
                .resolve(ruleId + ".rule");
    }

    public static Path definitionsCurrentRuleFile(String basePath, String ruleId) {
        return currentRuleFile(basePath, VersionedBpmnFiles.ROOT_DEFINITIONS, ruleId);
    }

    public static Path versionsDir(String basePath, String root, String ruleId) {
        return VersionedBpmnFiles.rootDir(basePath, root)
                .resolve(ROOT_BUSINESS_RULES)
                .resolve(ruleId)
                .resolve("versions");
    }

    /**
     * staging root({@code deploy-request}/{@code deploy-apply}) 아래
     * {@code businessRules/{id}.rule} 단위 path 목록.
     */
    public static List<String> listRuleDefinitionPaths(String basePath, String root) throws IOException {
        Path rulesRoot = VersionedBpmnFiles.rootDir(basePath, root).resolve(ROOT_BUSINESS_RULES);
        Set<String> paths = new LinkedHashSet<>();
        if (!Files.isDirectory(rulesRoot)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(rulesRoot)) {
            files.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.toLowerCase().endsWith(".rule"))
                    .forEach(name -> paths.add(ROOT_BUSINESS_RULES + "/" + name));
        }
        List<String> sorted = new ArrayList<>(paths);
        sorted.sort(String::compareTo);
        return sorted;
    }

    public static Optional<String> findHighestVersion(String basePath, String root, String ruleId)
            throws IOException {
        Path dir = versionsDir(basePath, root, ruleId);
        if (!Files.isDirectory(dir)) {
            return Optional.empty();
        }
        List<String> versions = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.toLowerCase().endsWith(".rule"))
                    .map(name -> name.substring(0, name.length() - ".rule".length()))
                    .filter(VersionedBpmnFiles::isDotSeparatedNumericVersion)
                    .forEach(versions::add);
        }
        if (versions.isEmpty()) {
            return Optional.empty();
        }
        versions.sort(Comparator.comparing((String v) -> v, VersionedBpmnFiles::compareDotSeparatedNumericVersions)
                .reversed());
        return Optional.of(versions.get(0));
    }

    /**
     * definitions 쪽 다음 버전.
     * 버전 파일이 없으면 {@code 1.0}, 있으면 최고 버전의 마지막 자리를 1 올린다.
     * 예: 없음 → 1.0, 1.1 → 1.2, 1.3 → 1.4
     */
    public static String nextVersion(String basePath, String ruleId) throws IOException {
        return findHighestVersion(basePath, VersionedBpmnFiles.ROOT_DEFINITIONS, ruleId)
                .map(VersionedBpmnFiles::incrementVersion)
                .orElse("1.0");
    }

    public static String readCurrentRule(String basePath, String root, String ruleId) throws IOException {
        Path file = currentRuleFile(basePath, root, ruleId);
        if (!Files.isRegularFile(file)) {
            throw new IOException("Rule file not found: " + file);
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    public static String readVersionRule(String basePath, String root, String ruleId, String version)
            throws IOException {
        Path file = versionsDir(basePath, root, ruleId).resolve(version + ".rule");
        if (!Files.isRegularFile(file)) {
            throw new IOException("Rule version file not found: " + file);
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    public static void writeCurrentRule(String basePath, String root, String ruleId, String content)
            throws IOException {
        Path file = currentRuleFile(basePath, root, ruleId);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content != null ? content : "", StandardCharsets.UTF_8);
    }

    public static void writeVersionRule(String basePath, String root, String ruleId, String version, String content)
            throws IOException {
        Path dir = versionsDir(basePath, root, ruleId);
        Files.createDirectories(dir);
        Path file = dir.resolve(version + ".rule");
        Files.writeString(file, content != null ? content : "", StandardCharsets.UTF_8);
    }

    /**
     * deploy-request|deploy-apply 의 {@code businessRules/{id}.rule} 과 {@code businessRules/{id}/} 트리 삭제.
     */
    public static void deleteRuleStagingTree(String basePath, String root, String ruleId) throws IOException {
        Path current = currentRuleFile(basePath, root, ruleId);
        Files.deleteIfExists(current);

        Path ruleDir = VersionedBpmnFiles.rootDir(basePath, root).resolve(ROOT_BUSINESS_RULES).resolve(ruleId);
        if (!Files.exists(ruleDir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(ruleDir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    throw new RuntimeException("Failed to delete " + p, e);
                }
            });
        }
    }

    public static boolean definitionsCurrentExists(String basePath, String ruleId) {
        return Files.isRegularFile(definitionsCurrentRuleFile(basePath, ruleId));
    }

    private static String trimSlashes(String value) {
        String normalized = value;
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        while (normalized.endsWith("/") && normalized.length() > 1) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }
}
