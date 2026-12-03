package ru.ofd.marking.web.api;

import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ru.ofd.marking.service.StoreCatalogService;
import ru.ofd.marking.web.dto.StorePointDto;

@RestController
@RequestMapping("/api/store-points")
@CrossOrigin
public class StorePointController {

    private final StoreCatalogService catalog;

    public StorePointController(StoreCatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping
    public List<StorePointDto> list() {
        return catalog.list();
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public StoreCatalogService.ImportResult importFile(@RequestParam("file") MultipartFile file) throws IOException {
        return catalog.importWorkbook(file.getInputStream());
    }
}
