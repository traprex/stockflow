package br.com.traprex.stockflow;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {
    private static final int MAX_STOCK = 10_000_000;
    private static final int MAX_MOVEMENT = 1_000_000;
    private final JdbcTemplate jdbc;

    public InventoryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public enum Operation { IN, OUT }

    public record Product(long id, String sku, String name, String category,
                          int quantity, int minimumQuantity, OffsetDateTime createdAt) {}

    public record Movement(long id, long productId, String productSku, String productName,
                           Operation operation, int quantity, String reason,
                           int balanceBefore, int balanceAfter, OffsetDateTime createdAt) {}

    public record Summary(long products, long units, long lowStock, long emptyStock) {}

    public static final class NotFound extends RuntimeException {
        public NotFound(String message) { super(message); }
    }

    public static final class Conflict extends RuntimeException {
        public Conflict(String message) { super(message); }
    }

    public static final class Invalid extends RuntimeException {
        public Invalid(String message) { super(message); }
    }

    private Product product(ResultSet rs, int index) throws SQLException {
        return new Product(rs.getLong("id"), rs.getString("sku"),rs.getString("name"),
            rs.getString("category"),rs.getInt("quantity"),rs.getInt("minimum_quantity"),
            rs.getObject("created_at", OffsetDateTime.class));
    }

    private Movement movement(ResultSet rs, int index) throws SQLException {
        return new Movement(rs.getLong("id"),rs.getLong("product_id"),rs.getString("sku"),
            rs.getString("name"),Operation.valueOf(rs.getString("operation")),rs.getInt("quantity"),
            rs.getString("reason"),rs.getInt("balance_before"),rs.getInt("balance_after"),
            rs.getObject("created_at", OffsetDateTime.class));
    }

    private String requireText(String value, int max, String field) {
        if (value == null || value.isBlank() || value.strip().length()>max) {
            throw new Invalid(field + " deve conter entre 1 e " + max + " caracteres.");
        }
        return value.strip();
    }

    public List<Product> listProducts() {
        return jdbc.query("SELECT * FROM products ORDER BY name,id",this::product);
    }

    public Product getProduct(long id) {
        return jdbc.query("SELECT * FROM products WHERE id=?",this::product,id).stream()
            .findFirst().orElseThrow(()->new NotFound("Produto não encontrado."));
    }

    public Summary summary() {
        return jdbc.queryForObject("""
            SELECT COUNT(*) AS products, COALESCE(SUM(quantity), 0) AS units,
                   COALESCE(SUM(CASE WHEN quantity <= minimum_quantity THEN 1 ELSE 0 END),0) AS low_stock,
                   COALESCE(SUM(CASE WHEN quantity = 0 THEN 1 ELSE 0 END),0) AS empty_stock
            FROM products
            """,(rs,i)->new Summary(rs.getLong("products"),rs.getLong("units"),rs.getLong("low_stock"),rs.getLong("empty_stock")));
    }

    @Transactional
    public Product createProduct(String sku,String name,String category,Integer minimumQuantity) {
        String normalizedSku=requireText(sku,40,"SKU").toUpperCase(Locale.ROOT);
        if(!normalizedSku.matches("[A-Z0-9._-]+")) throw new Invalid("SKU aceita letras, números, ponto, hífen e sublinhado.");
        String normalizedName=requireText(name,120,"Nome");
        String normalizedCategory=requireText(category,80,"Categoria");
        if(minimumQuantity==null || minimumQuantity<0 || minimumQuantity>MAX_STOCK)
            throw new Invalid("Estoque mínimo deve estar entre 0 e 10.000.000.");
        var keys=new GeneratedKeyHolder();
        try {
            jdbc.update(connection->{
                var stmt=connection.prepareStatement(
                    "INSERT INTO products(sku,name,category,minimum_quantity) VALUES(?,?,?,?)",
                    new String[]{"id"});
                stmt.setString(1,normalizedSku);stmt.setString(2,normalizedName);
                stmt.setString(3,normalizedCategory);stmt.setInt(4,minimumQuantity);
                return stmt;
            },keys);
        } catch(DuplicateKeyException e) {
            throw new Conflict("Já existe um produto com esse SKU.");
        }
        return getProduct(Objects.requireNonNull(keys.getKey()).longValue());
    }

    @Transactional
    public Movement recordMovement(long productId,Operation operation,Integer quantity,String reason) {
        if(operation==null) throw new Invalid("Operação é obrigatória (IN ou OUT).");
        if(quantity==null || quantity<1 || quantity>MAX_MOVEMENT)
            throw new Invalid("Quantidade deve estar entre 1 e 1.000.000.");
        String normalizedReason=requireText(reason,200,"Motivo");

        // SELECT FOR UPDATE adquire lock de linha até commit/rollback.
        // O saldo é sempre calculado a partir do valor efetivamente bloqueado, não de um snapshot anterior.
        Product p=jdbc.query("SELECT * FROM products WHERE id=? FOR UPDATE",this::product,productId)
            .stream().findFirst().orElseThrow(()->new NotFound("Produto não encontrado."));
        int before=p.quantity();
        if(operation==Operation.OUT && quantity>before)
            throw new Conflict("Saldo insuficiente para realizar a saída.");
        long provisional=operation==Operation.IN?(long)before+quantity:before-quantity;
        if(provisional>MAX_STOCK) throw new Conflict("Limite de estoque excedido.");
        int after=(int)provisional;

        jdbc.update("UPDATE products SET quantity=? WHERE id=?",after,productId);
        var keys=new GeneratedKeyHolder();
        // O UPDATE e o INSERT compartilham a mesma transação; falha no histórico reverte o saldo.
        jdbc.update(connection->{
            var stmt=connection.prepareStatement("""
                INSERT INTO movements(product_id,operation,quantity,reason,balance_before,balance_after)
                VALUES(?,?,?,?,?,?)
                """,new String[]{"id"});
            stmt.setLong(1,productId);stmt.setString(2,operation.name());stmt.setInt(3,quantity);
            stmt.setString(4,normalizedReason);stmt.setInt(5,before);stmt.setInt(6,after);
            return stmt;
        },keys);
        long movementId=Objects.requireNonNull(keys.getKey()).longValue();
        return jdbc.queryForObject("""
            SELECT m.*,p.sku,p.name FROM movements m JOIN products p ON p.id=m.product_id WHERE m.id=?
            """,this::movement,movementId);
    }

    public List<Movement> listMovements(Long productId,int limit) {
        if(limit<1 || limit>200)throw new Invalid("Limite deve estar entre 1 e 200.");
        String base="SELECT m.*,p.sku,p.name FROM movements m JOIN products p ON p.id=m.product_id ";
        if(productId!=null) {
            getProduct(productId);
            return jdbc.query(base+"WHERE m.product_id=? ORDER BY m.id DESC LIMIT ?",this::movement,productId,limit);
        }
        return jdbc.query(base+"ORDER BY m.id DESC LIMIT ?",this::movement,limit);
    }
}
