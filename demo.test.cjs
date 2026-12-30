const test=require("node:test");
const assert=require("node:assert/strict");
const {addProduct,recordMovement,summary,stockStatus,seed}=require("./demo.js");
const empty=()=>({products:[],movements:[]});
const product=()=>addProduct(empty(),{sku:"TEST-1",name:"Produto fictício",category:"Teste",minimumQuantity:3});

test("cadastro começa com saldo zero",()=>{
 const s=product();assert.equal(s.products[0].quantity,0);assert.equal(stockStatus(s.products[0]),"empty");assert.equal(s.movements.length,0);
});
test("SKU duplicado normalizado é recusado",()=>{
 assert.throws(()=>addProduct(product(),{sku:" test-1 ",name:"Duplicado",category:"Teste",minimumQuantity:1}),/Já existe/);
});
test("histórico de entrada e saída mantém saldos coerentes",()=>{
 let s=recordMovement(product(),{productId:1,operation:"IN",quantity:8,reason:"Compra"});
 s=recordMovement(s,{productId:1,operation:"OUT",quantity:5,reason:"Venda"});
 assert.equal(s.products[0].quantity,3);assert.equal(stockStatus(s.products[0]),"low");
 assert.deepEqual(s.movements.map(m=>[m.balanceBefore,m.balanceAfter]),[[8,3],[0,8]]);
});
test("saída insuficiente não altera saldo nem histórico",()=>{
 const s=recordMovement(product(),{productId:1,operation:"IN",quantity:5,reason:"Compra"});
 const snapshot=JSON.stringify(s);
 assert.throws(()=>recordMovement(s,{productId:1,operation:"OUT",quantity:6,reason:"Venda"}),/insuficiente/);
 assert.equal(JSON.stringify(s),snapshot);
});
test("quantidades inválidas são recusadas",()=>{
 for(const quantity of [0,-1,1.5,1_000_001])assert.throws(()=>recordMovement(product(),{productId:1,operation:"IN",quantity,reason:"Teste"}),/Quantidade/);
});
test("operações e produto inexistentes são recusados",()=>{
 assert.throws(()=>recordMovement(product(),{productId:999,operation:"IN",quantity:1,reason:"Teste"}),/não encontrado/);
 assert.throws(()=>recordMovement(product(),{productId:1,operation:"RESET",quantity:1,reason:"Teste"}),/Operação/);
});
test("resumo considera sem estoque e baixo estoque",()=>{
 let s=product();s=addProduct(s,{sku:"OUTRO",name:"Outro",category:"Teste",minimumQuantity:3});
 s=recordMovement(s,{productId:1,operation:"IN",quantity:6,reason:"Compra"});
 assert.deepEqual(summary(s),{products:2,units:6,lowStock:1,emptyStock:1});
});
test("dados iniciais fictícios têm rastreabilidade e saldo não negativo",()=>{
 const s=seed();assert.equal(s.products.length,8);assert.equal(s.movements.length,14);
 assert.ok(s.products.every(p=>p.quantity>=0));assert.equal(summary(s).emptyStock,1);
});
