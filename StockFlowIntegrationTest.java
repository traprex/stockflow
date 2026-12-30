package br.com.traprex.stockflow;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties={
    "spring.datasource.url=${STOCKFLOW_TEST_DB_URL:jdbc:h2:mem:stockflow-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=15000}",
    "spring.datasource.username=${STOCKFLOW_TEST_DB_USER:sa}","spring.datasource.password=${STOCKFLOW_TEST_DB_PASSWORD:}","spring.datasource.driver-class-name=${STOCKFLOW_TEST_DB_DRIVER:org.h2.Driver}",
    "spring.sql.init.mode=always"
})
@AutoConfigureMockMvc
class StockFlowIntegrationTest {
    @Autowired InventoryService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @BeforeEach void clean(){
        jdbc.update("DELETE FROM movements");
        jdbc.update("DELETE FROM products");
    }

    private InventoryService.Product product(String sku){
        return service.createProduct(sku,"Produto de teste","Acessórios",3);
    }

    @Test void newProductStartsWithZeroStock(){
        var p=product("SKU-01");
        assertEquals(0,p.quantity());
        assertEquals("SKU-01",service.getProduct(p.id()).sku());
        assertEquals(0,service.listMovements(p.id(),50).size());
        assertEquals(1,service.summary().emptyStock());
    }

    @Test void inboundOutboundAndOrderedHistory(){
        var p=product("MOUSE");
        var in=service.recordMovement(p.id(),InventoryService.Operation.IN,15,"Compra");
        var out=service.recordMovement(p.id(),InventoryService.Operation.OUT,4,"Venda");
        assertEquals(0,in.balanceBefore());assertEquals(15,in.balanceAfter());
        assertEquals(15,out.balanceBefore());assertEquals(11,out.balanceAfter());
        assertEquals(11,service.getProduct(p.id()).quantity());
        var history=service.listMovements(p.id(),50);
        assertEquals(2,history.size());
        assertEquals(out.id(),history.get(0).id());
        assertEquals(1,service.listMovements(p.id(),1).size());
    }

    @Test void insufficientBalanceDoesNotChangeStockOrHistory(){
        var p=product("KEYBOARD");
        service.recordMovement(p.id(),InventoryService.Operation.IN,5,"Compra");
        assertThrows(InventoryService.Conflict.class,()->service.recordMovement(p.id(),InventoryService.Operation.OUT,6,"Venda"));
        assertEquals(5,service.getProduct(p.id()).quantity());
        assertEquals(1,service.listMovements(p.id(),50).size());
    }

    @Test void duplicateSkuIsRejectedCaseInsensitive(){
        product("ABC");
        assertThrows(InventoryService.Conflict.class,()->product("abc"));
        assertEquals(1,service.listProducts().size());
    }

    @Test void invalidQuantitiesUnknownProductsAndLimitAreRejected(){
        var p=product("TEST");
        for(int amount:new int[]{0,-1,1_000_001}){
            assertThrows(InventoryService.Invalid.class,()->service.recordMovement(p.id(),InventoryService.Operation.IN,amount,"Compra"));
        }
        assertThrows(InventoryService.NotFound.class,()->service.recordMovement(-100,InventoryService.Operation.IN,1,"Compra"));
        assertThrows(InventoryService.Invalid.class,()->service.listMovements(null,0));
        assertEquals(0,service.getProduct(p.id()).quantity());
    }

    @Test void summarySeparatesEmptyAndLowStock(){
        var a=product("A");var b=product("B");var c=product("C");
        service.recordMovement(a.id(),InventoryService.Operation.IN,2,"Compra");
        service.recordMovement(b.id(),InventoryService.Operation.IN,7,"Compra");
        var summary=service.summary();
        assertEquals(3,summary.products());assertEquals(9,summary.units());
        assertEquals(2,summary.lowStock());assertEquals(1,summary.emptyStock());
    }

    @Test void concurrentWithdrawalsCannotOversell() throws Exception {
        var p=product("CONCURRENT");
        service.recordMovement(p.id(),InventoryService.Operation.IN,5,"Saldo inicial");
        var pool=Executors.newFixedThreadPool(10);
        var ready=new CountDownLatch(10);var start=new CountDownLatch(1);
        var success=new AtomicInteger();var rejected=new AtomicInteger();
        var tasks=new ArrayList<Future<?>>();
        try{
            for(int i=0;i<10;i++)tasks.add(pool.submit(()->{
                ready.countDown();
                try{
                    if(!start.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Timeout de sincronização");
                    service.recordMovement(p.id(),InventoryService.Operation.OUT,1,"Saída concorrente");
                    success.incrementAndGet();
                }catch(InventoryService.Conflict e){rejected.incrementAndGet();}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new RuntimeException(e);}
            }));
            assertTrue(ready.await(10,TimeUnit.SECONDS));start.countDown();
            for(var task:tasks)task.get(20,TimeUnit.SECONDS);
        }finally{start.countDown();pool.shutdownNow();}
        assertEquals(5,success.get());assertEquals(5,rejected.get());
        assertEquals(0,service.getProduct(p.id()).quantity());
        assertEquals(6,service.listMovements(p.id(),50).size());
    }

    @Test void databaseFailureWhenAppendingHistoryRollsBackProductBalance(){
        var p=product("ROLLBACK");
        jdbc.execute("ALTER TABLE movements ADD CONSTRAINT reject_for_test CHECK (reason <> 'FORCE_TEST_ROLLBACK')");
        try {
            assertThrows(DataIntegrityViolationException.class,()->service.recordMovement(p.id(),InventoryService.Operation.IN,12,"FORCE_TEST_ROLLBACK"));
            assertEquals(0,service.getProduct(p.id()).quantity());
            assertEquals(0,service.listMovements(p.id(),50).size());
        } finally {
            jdbc.execute("ALTER TABLE movements DROP CONSTRAINT reject_for_test");
        }
    }

    @Test void restEntryPointValidatesAndReturnsBusinessErrors() throws Exception {
        var created=mvc.perform(post("/api/products").contentType(MediaType.APPLICATION_JSON)
            .content(""" 
                {"sku":"API-1","name":"Monitor teste","category":"Monitores","minimumQuantity":2}
                """)).andExpect(status().isCreated()).andExpect(jsonPath("$.quantity").value(0))
            .andReturn().getResponse().getContentAsString();
        long id=json.readTree(created).get("id").asLong();
        mvc.perform(post("/api/movements").contentType(MediaType.APPLICATION_JSON)
            .content("{\"productId\":"+id+",\"operation\":\"OUT\",\"quantity\":1,\"reason\":\"Venda\"}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("conflict"));
        mvc.perform(post("/api/movements").contentType(MediaType.APPLICATION_JSON)
            .content("{\"productId\":"+id+",\"operation\":\"IN\",\"quantity\":6,\"reason\":\"Compra\"}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.balanceAfter").value(6));
        mvc.perform(post("/api/movements").contentType(MediaType.APPLICATION_JSON)
            .content("{\"productId\":"+id+",\"operation\":\"IN\",\"quantity\":0,\"reason\":\"Inválido\"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/products/"+id)).andExpect(status().isOk()).andExpect(jsonPath("$.quantity").value(6));
        mvc.perform(get("/api/movements").param("productId",String.valueOf(id))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/products/9999999")).andExpect(status().isNotFound());
        mvc.perform(get("/api/summary")).andExpect(status().isOk()).andExpect(jsonPath("$.units").value(6));
    }

    @Test void databaseConstraintsProvideDefenseInDepth(){
        var p=product("CHECK");
        assertThrows(DataIntegrityViolationException.class,()->jdbc.update("UPDATE products SET quantity=-1 WHERE id=?",p.id()));
        assertThrows(DataIntegrityViolationException.class,()->jdbc.update(
            "INSERT INTO movements(product_id,operation,quantity,reason,balance_before,balance_after) VALUES(?,?,?,?,?,?)",
            p.id(),"OUT",3,"Inválida",5,5));
        assertEquals(0,service.getProduct(p.id()).quantity());
    }

    @Test void staticDemoAssetsAndHealthAreServed() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk());
        mvc.perform(get("/index.html")).andExpect(status().isOk());
        mvc.perform(get("/style.css")).andExpect(status().isOk());
        mvc.perform(get("/demo.js")).andExpect(status().isOk());
        mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.service").value("stockflow"));
    }
}
