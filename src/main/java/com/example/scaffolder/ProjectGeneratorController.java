package com.example.scaffolder;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
    @PostMapping(value = "/generate", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> generate(@Valid @RequestBody Request request) throws IOException {
        byte[] bytes = zip(request);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + request.artifactId() + ".zip\"").body(bytes);
    }

    private byte[] zip(Request r) throws IOException {
        String root = r.artifactId() + "/", pkgPath = r.packageName().replace('.', '/');
        String base = pascal(r.serviceNameOrTitle());
        if (base.endsWith("Service") && base.length() > 7) base = base.substring(0, base.length() - 7);
        String svc = base + "Service", ctrl = base + "Controller", pkg = base.toLowerCase(Locale.ROOT);
        String endpoint = "/api/v1/" + pkg.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
        Map<String, String> f = new LinkedHashMap<>();
        f.put("pom.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd"><modelVersion>4.0.0</modelVersion>
                <parent><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-parent</artifactId><version>%s</version><relativePath/></parent>
                <groupId>%s</groupId><artifactId>%s</artifactId><version>0.0.1-SNAPSHOT</version><properties><java.version>%s</java.version></properties>
                <dependencies><dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-web</artifactId></dependency><dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-validation</artifactId></dependency><dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-actuator</artifactId></dependency><dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-test</artifactId><scope>test</scope></dependency></dependencies>
                <build><plugins>
                  <plugin><groupId>org.springframework.boot</groupId><artifactId>spring-boot-maven-plugin</artifactId></plugin>
                  <plugin><groupId>org.openapitools</groupId><artifactId>openapi-generator-maven-plugin</artifactId><version>7.28.0</version>
                    <executions><execution><id>generate-openapi-models</id><goals><goal>generate</goal></goals><configuration>
                      <inputSpec>${project.basedir}/src/main/resources/api/api.yaml</inputSpec><generatorName>spring</generatorName>
                      <modelPackage>${project.groupId}.model</modelPackage><generateApis>false</generateApis><generateModels>true</generateModels><generateSupportingFiles>false</generateSupportingFiles>
                      <configOptions><useSpringBoot3>true</useSpringBoot3><useBeanValidation>true</useBeanValidation><documentationProvider>none</documentationProvider><annotationLibrary>none</annotationLibrary></configOptions>
                    </configuration></execution></executions>
                  </plugin>
                </plugins></build></project>
                """.formatted(r.bootVersion(), r.groupId(), r.artifactId(), r.javaVersion()));
        f.put("README.md", "# " + r.artifactId() + "\n\nGenerated Spring Boot " + r.bootVersion() + " project using Java " + r.javaVersion() + ".\n\n`GET /` returns API information. Actuator health endpoints: `/actuator/health`, `/actuator/health/liveness`, and `/actuator/health/readiness`. The `" + ctrl + "` supports GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS, and TRACE at `" + endpoint + "`.\n\nOpenAPI Generator reads `src/main/resources/api/api.yaml` and generates model classes during `mvn clean compile` under `target/generated-sources/openapi`. Update the YAML schemas to define your models.\n\nThe `" + svc + "` class contains a commented business-logic sample. Database settings in `application.yaml` are commented until persistence is configured.\n");
        f.put(".gitignore", "target/\n.idea/\n.vscode/\n*.iml\n.env\n");
        f.put("src/main/resources/application.yaml", "spring:\n  application:\n    name: " + r.artifactId() + "\n  # datasource:\n  #   url: ${DB_URL:jdbc:postgresql://localhost:5432/app}\n  #   username: ${DB_USERNAME:app}\n  #   password: ${DB_PASSWORD:app}\n  # jpa:\n  #   open-in-view: false\n  #   hibernate:\n  #     ddl-auto: validate\nserver:\n  port: ${PORT:8080}\nmanagement:\n  endpoints:\n    web:\n      exposure:\n        include: health,info\n  endpoint:\n    health:\n      show-details: never\n      probes:\n        enabled: true\n      group:\n        liveness:\n          include: livenessState\n        readiness:\n          include: readinessState\n");
        f.put("src/main/resources/api/api.yaml", "openapi: 3.0.3\ninfo:\n  title: " + r.artifactId() + " API\n  version: 1.0.0\npaths: {}\ncomponents:\n  schemas:\n    Dashboard:\n      type: object\n      required: [id, title]\n      properties:\n        id:\n          type: string\n          format: uuid\n        title:\n          type: string\n          minLength: 1\n          maxLength: 120\n");
        String app = pascal(r.artifactId());
        f.put("src/main/java/" + pkgPath + "/" + app + "Application.java", "package " + r.packageName() + ";\nimport org.springframework.boot.SpringApplication;\nimport org.springframework.boot.autoconfigure.SpringBootApplication;\n@SpringBootApplication\npublic class " + app + "Application { public static void main(String[] args) { SpringApplication.run(" + app + "Application.class,args); } }\n");
        String sub = r.packageName() + "." + pkg;
        f.put("src/main/java/" + pkgPath + "/" + pkg + "/" + svc + ".java", "package " + sub + ";\nimport org.springframework.stereotype.Service;\n@Service\npublic class " + svc + " {\n    public void execute() {\n        // TODO: implement business logic.\n        /* Example statements (replace with your implementation):\n         * var result = repository.findAll();\n         * return result;\n         */\n    }\n}\n");
        f.put("src/main/java/" + pkgPath + "/" + pkg + "/" + ctrl + ".java", "package " + sub + ";\nimport org.springframework.http.ResponseEntity;\nimport org.springframework.web.bind.annotation.*;\n@RestController\n@RequestMapping(\"" + endpoint + "\")\npublic class " + ctrl + " {\n private final " + svc + " service;\n public " + ctrl + "(" + svc + " service){this.service=service;}\n @GetMapping public ResponseEntity<Void> get(){service.execute();return ResponseEntity.ok().build();}\n @RequestMapping(method=RequestMethod.HEAD) public ResponseEntity<Void> head(){service.execute();return ResponseEntity.ok().build();}\n @PostMapping public ResponseEntity<Void> post(){service.execute();return ResponseEntity.status(201).build();}\n @PutMapping public ResponseEntity<Void> put(){service.execute();return ResponseEntity.noContent().build();}\n @PatchMapping public ResponseEntity<Void> patch(){service.execute();return ResponseEntity.noContent().build();}\n @DeleteMapping public ResponseEntity<Void> delete(){service.execute();return ResponseEntity.noContent().build();}\n @RequestMapping(method=RequestMethod.OPTIONS) public ResponseEntity<Void> options(){return ResponseEntity.noContent().build();}\n @RequestMapping(method=RequestMethod.TRACE) public ResponseEntity<Void> trace(){return ResponseEntity.noContent().build();}\n}\n");
        f.put("src/main/java/" + pkgPath + "/common/RootController.java", "package " + r.packageName() + ".common;\nimport org.springframework.web.bind.annotation.*;\nimport java.util.Map;\n@RestController\npublic class RootController { @GetMapping(\"/\") public Map<String,String> root(){return Map.of(\"application\",\"" + r.artifactId() + "\",\"status\",\"UP\",\"api\",\"" + endpoint + "\",\"health\",\"/actuator/health\");} }\n");
        f.put("src/test/java/" + pkgPath + "/" + app + "ApplicationTests.java", "package " + r.packageName() + ";\nimport org.junit.jupiter.api.Test;\nimport org.springframework.boot.test.context.SpringBootTest;\n@SpringBootTest class " + app + "ApplicationTests { @Test void contextLoads() {} }\n");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            for (var e : f.entrySet()) {
                z.putNextEntry(new ZipEntry(root + e.getKey()));
                z.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private String pascal(String value) {
        String normalized = value.trim().replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("([A-Z])([A-Z][a-z])", "$1 $2");
        StringBuilder b = new StringBuilder();
        for (String w : normalized.split("[^A-Za-z0-9]+")) {
            if (!w.isEmpty()) {
                String x = w.toLowerCase(Locale.ROOT);
                b.append(Character.toUpperCase(x.charAt(0))).append(x.substring(1));
            }
        }
        return b.toString();
    }

    public record Request(@NotBlank @Pattern(regexp = "[A-Za-z][A-Za-z0-9_-]{0,49}") String artifactId,
                          @NotBlank @Pattern(regexp = "[A-Za-z][A-Za-z0-9 _-]{0,79}") String serviceNameOrTitle,
                          @NotBlank @Pattern(regexp = "[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*") String packageName,
                          @NotBlank @Pattern(regexp = "[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*") String groupId,
                          @NotBlank @Pattern(regexp = "\\d+\\.\\d+\\.\\d+([.-][A-Za-z0-9.-]+)?") String bootVersion,
                          @NotBlank @Pattern(regexp = "17|21") String javaVersion) {
    }
}
