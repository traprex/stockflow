"use strict";
// Motor de regras da demonstração, independente do backend Java.
const MAX_STOCK=10_000_000, MAX_MOVEMENT=1_000_000;
function textValue(value,label,max){if(typeof value!=="string"||!value.trim()||value.trim().length>max)throw Error(label+" deve conter de 1 a "+max+" caracteres.");return value.trim();}
function nextId(items){return items.reduce((max,v)=>Math.max(max,v.id),0)+1;}
function addProduct(state,data){
 const sku=textValue(data.sku,"SKU",40).toUpperCase();
 if(!/^[A-Z0-9._-]+$/.test(sku))throw Error("SKU aceita letras, números, ponto, hífen e sublinhado.");
 if(state.products.some(p=>p.sku===sku))throw Error("Já existe um produto com esse SKU.");
 const name=textValue(data.name,"Nome",120),category=textValue(data.category,"Categoria",80);
 if(!Number.isInteger(data.minimumQuantity)||data.minimumQuantity<0||data.minimumQuantity>MAX_STOCK)throw Error("Informe um estoque mínimo válido (0 a 10.000.000).");
 const p={id:nextId(state.products),sku,name,category,quantity:0,minimumQuantity:data.minimumQuantity,createdAt:new Date().toISOString()};
 return {...state,products:[...state.products,p]};
}
function recordMovement(state,data){
 const p=state.products.find(p=>p.id===data.productId);
 if(!p)throw Error("Produto não encontrado.");
 if(!["IN","OUT"].includes(data.operation))throw Error("Operação inválida.");
 if(!Number.isInteger(data.quantity)||data.quantity<1||data.quantity>MAX_MOVEMENT)throw Error("Quantidade deve ser um inteiro entre 1 e 1.000.000.");
 const reason=textValue(data.reason,"Motivo",200);
 const before=p.quantity,after=before+(data.operation==="IN"?data.quantity:-data.quantity);
 if(after<0)throw Error("Saldo insuficiente: não é possível deixar o estoque negativo.");
 if(after>MAX_STOCK)throw Error("Limite de estoque excedido.");
 const movement={id:nextId(state.movements),productId:p.id,productSku:p.sku,productName:p.name,operation:data.operation,quantity:data.quantity,reason,balanceBefore:before,balanceAfter:after,createdAt:new Date().toISOString()};
 return {...state,products:state.products.map(v=>v.id===p.id?{...v,quantity:after}:v),movements:[movement,...state.movements]};
}
function stockStatus(p){return p.quantity===0?"empty":p.quantity<=p.minimumQuantity?"low":"healthy";}
function summary(state){return {products:state.products.length,units:state.products.reduce((s,p)=>s+p.quantity,0),lowStock:state.products.filter(p=>p.quantity<=p.minimumQuantity).length,emptyStock:state.products.filter(p=>p.quantity===0).length};}
function seed(){
 let s={products:[],movements:[]};
 const items=[
 ["MON-001","Monitor IPS 24”","Monitores",10,34],
 ["MOU-100","Mouse ergonômico","Periféricos",12,48],
 ["KEY-200","Teclado mecânico","Periféricos",8,5],
 ["CAB-001","Cabo USB-C","Acessórios",20,92],
 ["HUB-004","Hub USB 4 portas","Acessórios",10,8],
 ["SSD-500","SSD NVMe 500 GB","Componentes",15,23],
 ["RAM-016","Memória DDR4 16 GB","Componentes",10,0],
 ["NOTE-14","Notebook 14 polegadas","Computadores",4,12]
 ];
 items.forEach(([sku,name,category,minimumQuantity,quantity])=>{
  s=addProduct(s,{sku,name,category,minimumQuantity});
  const id=s.products.at(-1).id;
  if(quantity>0){s=recordMovement(s,{productId:id,operation:"IN",quantity:quantity+3,reason:"Recebimento de lote fictício"});s=recordMovement(s,{productId:id,operation:"OUT",quantity:3,reason:"Venda demonstrativa"});}
 });
 return s;
}
if(typeof module!=="undefined"&&module.exports)module.exports={addProduct,recordMovement,stockStatus,summary,seed};

if(typeof document!=="undefined"){
 const $=id=>document.getElementById(id);
 const el=(tag,cls,text)=>{const n=document.createElement(tag);if(cls)n.className=cls;if(text!==undefined)n.textContent=text;return n;};
 const button=(cls,text,fn)=>{const b=el("button",cls,text);b.type="button";b.addEventListener("click",fn);return b;};
 const option=(select,value,text)=>{const o=el("option","",text);o.value=value;select.append(o);};
 const fmt=n=>Number(n).toLocaleString("pt-BR");
 const STATUS={healthy:"Adequado",low:"Estoque baixo",empty:"Sem estoque"};
 let state;
 try{const saved=JSON.parse(sessionStorage.getItem("stockflow.demo.v1")||"null");state=saved&&Array.isArray(saved.products)&&Array.isArray(saved.movements)?saved:seed();}catch{state=seed();}
 function save(){try{sessionStorage.setItem("stockflow.demo.v1",JSON.stringify(state));}catch{}}
 function notify(message){$("toast").textContent=message;clearTimeout(notify.t);notify.t=setTimeout(()=>$("toast").textContent="",3400);}
 function renderStats(){
  const {products,units,lowStock,emptyStock}=summary(state);
  const data=[["Produtos cadastrados",products,"SKUs no catálogo",""],["Unidades em estoque",units,"Saldo físico simulado",""],["Estoque baixo",lowStock,"Inclui itens sem saldo","warn"],["Sem estoque",emptyStock,"Reposição prioritária","danger"]];
  $("stats").replaceChildren(...data.map(([name,value,label,cls])=>{const d=el("div","stat"+(cls?" "+cls:""));d.append(el("small","",name),el("strong","",fmt(value)),el("em","",label));return d;}));
 }
 function renderCategory(){
  const cats={};state.products.forEach(p=>cats[p.category]=(cats[p.category]||0)+p.quantity);
  const ordered=Object.entries(cats).sort((a,b)=>b[1]-a[1]),chart=$("categoryChart");chart.replaceChildren();
  if(!ordered.length){chart.append(el("p","empty","Nenhuma categoria."));return;}
  const max=Math.max(1,...ordered.map(x=>x[1]));
  for(const [name,units] of ordered){const line=el("div","category-line"),label=el("div","bar-label"),track=el("div","bar-track"),fill=el("span","bar-fill");label.append(el("span","",name),el("span","",fmt(units)+" un."));fill.style.width=(units/max*100)+"%";track.append(fill);track.setAttribute("role","img");track.setAttribute("aria-label",name+": "+units+" unidades");line.append(label,track);chart.append(line);}
 }
 function renderAlerts(){
  const low=state.products.filter(p=>p.quantity<=p.minimumQuantity).sort((a,b)=>a.quantity-b.quantity),list=$("lowList");list.replaceChildren();$("alertBadge").textContent=low.length+" "+(low.length===1?"item":"itens");
  if(!low.length){list.append(el("p","empty","Níveis adequados: nenhuma reposição sinalizada."));return;}
  low.slice(0,5).forEach(p=>{const row=el("div","low-item"),info=el("div","low-item-info"),name=el("div");name.append(el("strong","",p.name),el("small","",p.sku+" · mínimo "+fmt(p.minimumQuantity)));info.append(el("span","box-icon","▦"),name);row.append(info,button("quick-move",fmt(p.quantity)+" un. · Repor",()=>openMovement(p.id,"IN")));list.append(row);});
  if(low.length>5)list.append(el("p","helper","+"+(low.length-5)+" outros itens. Consulte o inventário."));
 }
 function renderOptions(){
  const select=$("categoryFilter"),value=select.value;select.replaceChildren();option(select,"","Todas as categorias");
  [...new Set(state.products.map(p=>p.category))].sort().forEach(c=>option(select,c,c));
  if([...select.options].some(o=>o.value===value))select.value=value;
 }
 function renderProducts(){
  const query=$("search").value.trim().toLocaleLowerCase("pt-BR"),cat=$("categoryFilter").value,status=$("stockFilter").value;
  const products=state.products.filter(p=>(!query||[p.name,p.sku,p.category].join(" ").toLocaleLowerCase("pt-BR").includes(query))&&(!cat||p.category===cat)&&(!status||(status==="low"?p.quantity<=p.minimumQuantity:stockStatus(p)===status)));
  const rows=$("products");rows.replaceChildren();
  products.forEach(p=>{
   const tr=el("tr"),name=el("td"),wrap=el("div","product-name"),meta=el("div");meta.append(el("strong","",p.name),el("small","",p.sku));wrap.append(el("span","box-icon","▦"),meta);name.append(wrap);
   const statusCell=el("td");statusCell.append(el("span","status "+stockStatus(p),STATUS[stockStatus(p)]));
   const action=el("td");action.append(button("quick-move","Movimentar ↔",()=>openMovement(p.id)));
   tr.append(name,el("td","",p.category),el("td","number",fmt(p.quantity)),el("td","",fmt(p.minimumQuantity)),statusCell,action);rows.append(tr);
  });
  if(!products.length){const tr=el("tr"),td=el("td","empty","Nenhum produto encontrado.");td.colSpan=6;tr.append(td);rows.append(tr);}
  $("productCount").textContent=products.length+" de "+state.products.length+" produtos";
 }
 function renderMovements(){
  const filter=$("movementFilter").value,items=state.movements.filter(m=>!filter||m.operation===filter),body=$("movementRows");body.replaceChildren();
  items.forEach(m=>{const row=el("tr");row.append(el("td","",new Date(m.createdAt).toLocaleString("pt-BR",{dateStyle:"short",timeStyle:"short"})),
   el("td","",m.productName+" · "+m.productSku),el("td","movement "+(m.operation==="IN"?"in":"out"),(m.operation==="IN"?"+":"−")+fmt(m.quantity)+" "+(m.operation==="IN"?"Entrada":"Saída")),el("td","",m.reason),el("td","number",fmt(m.balanceBefore)+" → "+fmt(m.balanceAfter)));body.append(row);});
  if(!items.length){const tr=el("tr"),td=el("td","empty","Nenhuma movimentação.");td.colSpan=5;tr.append(td);body.append(tr);}
  $("movementCount").textContent=items.length+" movimentações";
 }
 function render(){renderStats();renderCategory();renderAlerts();renderOptions();renderProducts();renderMovements();}
 function updateBalance(){
  const p=state.products.find(p=>p.id===Number($("movementProduct").value)),amount=$("movementQuantity").valueAsNumber,op=$("movementOperation").value;
  $("currentBalance").textContent=p?fmt(p.quantity)+" un.":"—";
  const after=p&&Number.isInteger(amount)?p.quantity+(op==="IN"?amount:-amount):null;
  const valid=after!==null&&Number.isInteger(amount)&&amount>=1&&amount<=MAX_MOVEMENT&&after>=0&&after<=MAX_STOCK;
  $("balancePreview").textContent=after===null?"—":fmt(after)+" un.";
  $("balancePreview").parentElement.classList.toggle("error",!valid);
  $("saveMovement").disabled=!valid;
 }
 function openMovement(id,operation="IN"){
  if(!state.products.length){notify("Cadastre um produto primeiro.");return;}
  $("movementForm").reset();const select=$("movementProduct");select.replaceChildren();
  state.products.forEach(p=>option(select,p.id,p.name+" · "+p.sku));select.value=String(id||state.products[0].id);$("movementOperation").value=operation;$("movementQuantity").value=1;$("movementError").textContent="";updateBalance();$("movementDialog").showModal();
 }
 $("addProduct").addEventListener("click",()=>{$("productForm").reset();$("productError").textContent="";$("productDialog").showModal();});
 $("newMovement").addEventListener("click",()=>openMovement());
 $("productForm").addEventListener("submit",e=>{e.preventDefault();try{state=addProduct(state,{sku:$("productSku").value,name:$("productName").value,category:$("productCategory").value,minimumQuantity:$("productMinimum").valueAsNumber});save();$("productDialog").close();render();notify("Produto cadastrado com saldo zero.");}catch(error){$("productError").textContent=error.message;}});
 $("movementForm").addEventListener("submit",e=>{e.preventDefault();try{state=recordMovement(state,{productId:Number($("movementProduct").value),operation:$("movementOperation").value,quantity:$("movementQuantity").valueAsNumber,reason:$("movementReason").value});save();$("movementDialog").close();render();notify("Movimentação registrada. Saldo e histórico atualizados.");}catch(error){$("movementError").textContent=error.message;}});
 ["movementProduct","movementOperation","movementQuantity"].forEach(id=>$(id).addEventListener("input",updateBalance));
 ["search","categoryFilter","stockFilter"].forEach(id=>$(id).addEventListener("input",renderProducts));
 $("movementFilter").addEventListener("input",renderMovements);
 document.querySelectorAll("[data-close]").forEach(b=>b.addEventListener("click",()=>$(b.dataset.close).close()));
 document.querySelectorAll("[data-view]").forEach(b=>b.addEventListener("click",()=>{
  document.querySelectorAll("[data-view]").forEach(n=>n.classList.toggle("active",n===b));
  const view=b.dataset.view;$("dashboard").hidden=view!=="dashboard";$("inventory").hidden=view==="movements";$("movements").hidden=view==="inventory";
  $("pageTitle").textContent=view==="dashboard"?"Visão geral":view==="inventory"?"Produtos":"Movimentações";window.scrollTo({top:0,behavior:"smooth"});
 }));
 $("resetDemo").addEventListener("click",()=>{if(confirm("Restaurar os dados fictícios iniciais desta sessão?")){state=seed();save();$("search").value="";$("stockFilter").value="";$("categoryFilter").value="";$("movementFilter").value="";render();notify("Demonstração restaurada.");}});
 render();
}
