package com.example.scaffolder;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@RestController
@RequestMapping("/api/projects")
public class ProjectGeneratorController {
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    @PostMapping(value = "/generate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<byte[]> generate(
            @RequestParam("bootVersion") String bootVersion,
            @RequestParam("javaVersion") String javaVersion,
            @RequestParam("openApiYaml") MultipartFile openApiYaml) throws IOException {
        if (!bootVersion.matches("\\d+\\.\\d+\\.\\d+([.-][A-Za-z0-9.-]+)?")) {
            throw new IllegalArgumentException("Enter a valid Spring Boot version, for example 3.4.2.");
        }
        if (!javaVersion.matches("17|21")) {
            throw new IllegalArgumentException("Java version must be 17 or 21.");
        }
        if (openApiYaml == null || openApiYaml.isEmpty()) {
            throw new IllegalArgumentException("Upload an OpenAPI YAML file.");
        }

        byte[] specification = openApiYaml.getBytes();
        ProjectDetails details = detailsFrom(specification);
        byte[] projectZip = createZip(details, bootVersion, javaVersion, specification);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + details.artifactId() + ".zip\"")
                .body(projectZip);
    }

    private ProjectDetails detailsFrom(byte[] specification) {
        Map<String, Object> document;
        try {
            document = YAML.readValue(specification, new TypeReference<>() {});
        } catch (IOException ex) {
            throw new IllegalArgumentException("The uploaded file is not valid YAML.", ex);
        }
        if (document == null || !(document.get("openapi") instanceof String openApiVersion)
                || !openApiVersion.matches("3\\.(0|1)\\.\\d+.*")) {
            throw new IllegalArgumentException("Upload a valid OpenAPI 3.0 or 3.1 YAML document.");
        }
        if (!(document.get("info") instanceof Map<?, ?> info)) {
            throw new IllegalArgumentException("The OpenAPI YAML must contain an info section.");
        }
        String title = value(info.get("title"));
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("The OpenAPI info.title value is required.");
        }

        String serviceName = extension(info, "x-service-name", title);
        String artifactId = extension(info, "x-artifact-id", slug(title));
        String groupId = extension(info, "x-group-id", "com.generated");
        String basePackage = extension(info, "x-base-package", groupId + "." + pascal(artifactId).toLowerCase(Locale.ROOT));
        String serviceBase = pascal(serviceName);
        if (serviceBase.endsWith("Service") && serviceBase.length() > "Service".length()) {
            serviceBase = serviceBase.substring(0, serviceBase.length() - "Service".length());
        }
        if (serviceBase.isBlank()) {
            throw new IllegalArgumentException("The OpenAPI title must contain letters or numbers.");
        }
        if (!artifactId.matches("[A-Za-z][A-Za-z0-9_-]{0,49}")) {
            throw new IllegalArgumentException("info.x-artifact-id must be a valid Maven artifact ID.");
        }
        if (!groupId.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*")) {
            throw new IllegalArgumentException("info.x-group-id must be a valid Maven group ID.");
        }
        if (!basePackage.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*")) {
            throw new IllegalArgumentException("info.x-base-package must be a valid Java package name.");
        }
        return new ProjectDetails(title, artifactId, groupId, basePackage, serviceBase);
    }

    private byte[] createZip(ProjectDetails details, String bootVersion, String javaVersion,
                             byte[] specification) throws IOException {
        String root = details.artifactId() + "/";
        String packagePath = details.basePackage().replace('.', '/');
        String serviceBase = details.serviceBase();
        String serviceClass = serviceBase + "Service";
        String controllerClass = serviceBase + "Controller";
        String servicePackage = serviceBase.toLowerCase(Locale.ROOT);
        String endpoint = "/api/v1/" + slug(serviceBase);
        Map<String, String> files = new LinkedHashMap<>();

        files.put("pom.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
                  <modelVersion>4.0.0</modelVersion>
                  <parent><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-parent</artifactId><version>%s</version><relativePath/></parent>
                  <groupId>%s</groupId><artifactId>%s</artifactId><version>0.0.1-SNAPSHOT</version>
                  <properties><java.version>%s</java.version></properties>
                  <dependencies>
                    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-web</artifactId></dependency>
                    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-validation</artifactId></dependency>
                    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-actuator</artifactId></dependency>
                    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency>
                  </dependencies>
                  <build><plugins>
                    <plugin><groupId>org.springframework.boot</groupId><artifactId>spring-boot-maven-plugin</artifactId></plugin>
                    <plugin><groupId>org.openapitools</groupId><artifactId>openapi-generator-maven-plugin</artifactId><version>7.28.0</version>
                      <executions><execution><id>generate-openapi-models</id><goals><goal>generate</goal></goals><configuration>
                        <inputSpec>${project.basedir}/src/main/resources/api/api.yaml</inputSpec>
                        <generatorName>spring</generatorName>
                        <modelPackage>%s.model</modelPackage>
                        <generateApis>false</generateApis><generateModels>true</generateModels><generateSupportingFiles>false</generateSupportingFiles>
                        <configOptions><useSpringBoot3>true</useSpringBoot3><useBeanValidation>true</useBeanValidation><documentationProvider>none</documentationProvider><annotationLibrary>none</annotationLibrary></configOptions>
                      </configuration></execution></executions>
                    </plugin>
                  </plugins></build>
                </project>
                """.formatted(bootVersion, details.groupId(), details.artifactId(), javaVersion, details.basePackage()));

        files.put("README.md", "# " + details.title() + "\n\nGenerated Spring Boot " + bootVersion + " project using Java " + javaVersion + ".\n\nThe uploaded OpenAPI document is at `src/main/resources/api/api.yaml`. The Maven plugin generates model classes from that document during `mvn clean compile`, under `target/generated-sources/openapi`.\n\n`GET /` returns API information. Actuator health endpoints are `/actuator/health`, `/actuator/health/liveness`, and `/actuator/health/readiness`. The generated `" + controllerClass + "` and `" + serviceClass + "` are starter extension points.\n\nDatabase settings in `application.yaml` are commented until persistence is configured.\n");
        files.put(".gitignore", "target/\n.idea/\n.vscode/\n*.iml\n.env\n");
        files.put("src/main/resources/application.yaml", "spring:\n  application:\n    name: " + details.artifactId() + "\n  # datasource:\n  #   url: ${DB_URL:jdbc:postgresql://localhost:5432/app}\n  #   username: ${DB_USERNAME:app}\n  #   password: ${DB_PASSWORD:app}\n  # jpa:\n  #   open-in-view: false\n  #   hibernate:\n  #     ddl-auto: validate\nserver:\n  port: ${PORT:8080}\nmanagement:\n  endpoints:\n    web:\n      exposure:\n        include: health,info\n  endpoint:\n    health:\n      show-details: never\n      probes:\n        enabled: true\n      group:\n        liveness:\n          include: livenessState\n        readiness:\n          include: readinessState\n");
        files.put("src/main/resources/api/api.yaml", new String(specification, StandardCharsets.UTF_8));

        String applicationClass = pascal(details.artifactId()) + "Application";
        files.put("src/main/java/" + packagePath + "/" + applicationClass + ".java",
                "package " + details.basePackage() + ";\nimport org.springframework.boot.SpringApplication;\nimport org.springframework.boot.autoconfigure.SpringBootApplication;\n@SpringBootApplication\npublic class " + applicationClass + " { public static void main(String[] args) { SpringApplication.run(" + applicationClass + ".class, args); } }\n");
        String subPackage = details.basePackage() + "." + servicePackage;
        files.put("src/main/java/" + packagePath + "/" + servicePackage + "/" + serviceClass + ".java",
                "package " + subPackage + ";\nimport org.springframework.stereotype.Service;\n@Service\npublic class " + serviceClass + " {\n    public void execute() {\n        // TODO: implement business logic.\n        /* Sample statements (replace with your implementation):\n         * var result = repository.findAll();\n         * return result;\n         */\n    }\n}\n");
        files.put("src/main/java/" + packagePath + "/" + servicePackage + "/" + controllerClass + ".java",
                "package " + subPackage + ";\nimport org.springframework.http.ResponseEntity;\nimport org.springframework.web.bind.annotation.*;\n@RestController\n@RequestMapping(\"" + endpoint + "\")\npublic class " + controllerClass + " {\n private final " + serviceClass + " service;\n public " + controllerClass + "(" + serviceClass + " service) { this.service = service; }\n @GetMapping public ResponseEntity<Void> get() { service.execute(); return ResponseEntity.ok().build(); }\n @RequestMapping(method=RequestMethod.HEAD) public ResponseEntity<Void> head() { service.execute(); return ResponseEntity.ok().build(); }\n @PostMapping public ResponseEntity<Void> post() { service.execute(); return ResponseEntity.status(201).build(); }\n @PutMapping public ResponseEntity<Void> put() { service.execute(); return ResponseEntity.noContent().build(); }\n @PatchMapping public ResponseEntity<Void> patch() { service.execute(); return ResponseEntity.noContent().build(); }\n @DeleteMapping public ResponseEntity<Void> delete() { service.execute(); return ResponseEntity.noContent().build(); }\n @RequestMapping(method=RequestMethod.OPTIONS) public ResponseEntity<Void> options() { return ResponseEntity.noContent().build(); }\n @RequestMapping(method=RequestMethod.TRACE) public ResponseEntity<Void> trace() { return ResponseEntity.noContent().build(); }\n}\n");
        files.put("src/main/java/" + packagePath + "/common/RootController.java",
                "package " + details.basePackage() + ".common;\nimport org.springframework.web.bind.annotation.*;\nimport java.util.Map;\n@RestController\npublic class RootController { @GetMapping(\"/\") public Map<String,String> root() { return Map.of(\"application\",\"" + details.artifactId() + "\",\"status\",\"UP\",\"api\",\"" + endpoint + "\",\"health\",\"/actuator/health\"); } }\n");
        return toZip(root, files);
    }

    private byte[] toZip(String root, Map<String, String> files) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            for (Map.Entry<String, String> entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(root + entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return output.toByteArray();
    }

    private String extension(Map<?, ?> info, String key, String fallback) {
        String value = value(info.get(key));
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private String value(Object value) {
        return value instanceof String string ? string.trim() : null;
    }

    private String slug(String text) {
        String slug = text.replaceAll("([a-z0-9])([A-Z])", "$1-$2")
                .replaceAll("([A-Z])([A-Z][a-z])", "$1-$2")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-|-$", "");
        return slug.isBlank() ? "generated-service" : slug;
    }

    private String pascal(String value) {
        String normalized = value.trim().replaceAll("([a-z0-9])([A-Z])", "$1 $2")
                .replaceAll("([A-Z])([A-Z][a-z])", "$1 $2");
        StringBuilder result = new StringBuilder();
        for (String word : normalized.split("[^A-Za-z0-9]+")) {
            if (!word.isEmpty()) {
                String lower = word.toLowerCase(Locale.ROOT);
                result.append(Character.toUpperCase(lower.charAt(0))).append(lower.substring(1));
            }
        }
        return result.toString();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleInvalidRequest(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(Map.of("error", exception.getMessage()));
    }

    private record ProjectDetails(String title, String artifactId, String groupId,
                                  String basePackage, String serviceBase) {}
}
