package br.com.traprex.stockflow;

import java.util.List;
import java.util.Map;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

@RestController
@RequestMapping("/api")
public class InventoryController {
    private final InventoryService inventory;

    public InventoryController(InventoryService inventory) {
        this.inventory=inventory;
    }

    public record CreateProduct(
        @NotBlank @Size(max=40) String sku,
        @NotBlank @Size(max=120) String name,
        @NotBlank @Size(max=80) String category,
        @NotNull @Min(0) @Max(10_000_000) Integer minimumQuantity
    ) {}

    public record CreateMovement(
        @NotNull @Positive Long productId,
        @NotNull InventoryService.Operation operation,
        @NotNull @Min(1) @Max(1_000_000) Integer quantity,
        @NotBlank @Size(max=200) String reason
    ) {}

    public record ErrorResponse(String error,String message) {}

    @GetMapping("/health")
    public Map<String,String> health(){return Map.of("service","stockflow","status","ok");}

    @GetMapping("/products")
    public List<InventoryService.Product> listProducts(){return inventory.listProducts();}

    @GetMapping("/products/{id}")
    public InventoryService.Product getProduct(@PathVariable long id){return inventory.getProduct(id);}

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryService.Product createProduct(@Valid @RequestBody CreateProduct data){
        return inventory.createProduct(data.sku(),data.name(),data.category(),data.minimumQuantity());
    }

    @GetMapping("/summary")
    public InventoryService.Summary summary(){return inventory.summary();}

    @PostMapping("/movements")
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryService.Movement move(@Valid @RequestBody CreateMovement data){
        return inventory.recordMovement(data.productId(),data.operation(),data.quantity(),data.reason());
    }

    @GetMapping("/movements")
    public List<InventoryService.Movement> listMovements(@RequestParam(required=false) Long productId,
                                                         @RequestParam(defaultValue="50") int limit){
        return inventory.listMovements(productId,limit);
    }

    // Mensagens de negócio em português, sem stack traces ou informações do banco.
    @ExceptionHandler(InventoryService.NotFound.class)
    ResponseEntity<ErrorResponse> notFound(InventoryService.NotFound e){
        return ResponseEntity.status(404).body(new ErrorResponse("not_found",e.getMessage()));
    }

    @ExceptionHandler(InventoryService.Conflict.class)
    ResponseEntity<ErrorResponse> conflict(InventoryService.Conflict e){
        return ResponseEntity.status(409).body(new ErrorResponse("conflict",e.getMessage()));
    }

    @ExceptionHandler({InventoryService.Invalid.class})
    ResponseEntity<ErrorResponse> invalid(InventoryService.Invalid e){
        return ResponseEntity.badRequest().body(new ErrorResponse("invalid_input",e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorResponse> validation(MethodArgumentNotValidException e){
        var field=e.getBindingResult().getFieldErrors().stream().findFirst();
        return ResponseEntity.badRequest().body(new ErrorResponse("invalid_input",
            "Verifique o campo "+field.map(f->f.getField()).orElse("informado")+"."));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> invalidJson(HttpMessageNotReadableException e){
        return ResponseEntity.badRequest().body(new ErrorResponse("invalid_json","Corpo JSON inválido ou valor não reconhecido."));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ErrorResponse> integrity(DataIntegrityViolationException e){
        return ResponseEntity.status(409).body(new ErrorResponse("integrity_error",
            "Movimentação não registrada: a integridade do estoque foi preservada."));
    }
}
