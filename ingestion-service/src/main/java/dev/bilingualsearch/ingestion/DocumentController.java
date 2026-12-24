package dev.bilingualsearch.ingestion;

import java.io.IOException;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/documents")
class DocumentController {

    record Accepted(UUID id, DocumentStatus status) {
    }

    private final DocumentService service;
    private final DocumentRepository documents;

    DocumentController(DocumentService service, DocumentRepository documents) {
        this.service = service;
        this.documents = documents;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<Accepted> upload(@RequestParam MultipartFile file, @RequestParam(required = false) String title)
            throws IOException {
        UUID id = service.submit(TextUpload.of(file.getOriginalFilename(), title, file.getBytes()));
        return ResponseEntity.accepted()
                .location(URI.create("/api/documents/" + id))
                .body(new Accepted(id, DocumentStatus.PENDING));
    }

    @GetMapping("/{id}")
    Document get(@PathVariable UUID id) {
        return documents.find(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No document with id " + id));
    }
}
