# StockFlow

> Laboratório de gestão de estoque: Java, Spring Boot, PostgreSQL e movimentações transacionais.

[**Abrir demonstração interativa**](https://traprex.github.io/stockflow/)

O StockFlow demonstra um problema clássico de sistemas empresariais: o registro confiável de entradas e saídas de mercadoria. O projeto separa duas partes:

- **Demonstração pública:** HTML, CSS e JavaScript independentes, com dados fictícios. Permite cadastrar produtos, registrar movimentações, controlar estoque mínimo, pesquisar por SKU e categoria, consultar histórico e acompanhar indicadores. Os dados ficam apenas na sessão do navegador. Não envia dados à API.
- **Backend local:** API REST real em Java 21 e Spring Boot 3.5.8, com PostgreSQL e transações JDBC.

## Funcionalidades e regras de negócio

| Funcionalidade | Regra |
|---|---|
| Cadastro de produto | SKU único normalizado, categoria e estoque mínimo |
| Estoque inicial | Todo novo produto começa com saldo zero |
| Entrada e saída | Quantidade inteira entre 1 e 1.000.000 |
| Saldo | Nunca negativo ou acima de 10.000.000 |
| Histórico | Produto, operação, quantidade, motivo, data, saldo anterior e saldo posterior |
| Estoque mínimo | Alerta para saldo igual ou inferior ao mínimo |
| Concorrência | Bloqueio de linha evita vender as mesmas unidades duas vezes |
| Consistência | Atualização do saldo e inserção do histórico na mesma transação |

### Como uma saída é registrada

1. Validar a operação e os parâmetros.
2. Dentro de uma transação, ler e bloquear o registro do produto com `SELECT ... FOR UPDATE`.
3. Comparar a quantidade solicitada ao saldo bloqueado.
4. Atualizar o saldo e inserir a movimentação.
5. Confirmar a transação; se o histórico falhar, o saldo também é revertido.

Além das validações da aplicação, o banco utiliza chaves estrangeiras, unicidade e restrições `CHECK` para proteger a integridade do estoque. O saldo é calculado com números inteiros.

## Arquitetura

- **Java 21 / Spring Boot 3.5.8:** controladores REST e serviço transacional.
- **Spring JDBC:** consultas parametrizadas e transações declarativas com `@Transactional`.
- **PostgreSQL:** esquema relacional SQL, restrições e lock de linha.
- **JUnit 5 / Spring Boot Test / MockMvc:** integração das rotas HTTP, serviço e banco real temporário.
- **HTML / CSS / JavaScript:** painel independente, responsivo e sem frameworks externos.
- **Docker Compose:** opção de execução local da API e do banco.

A organização propositalmente plana facilita a navegação. O arquivo `pom.xml` define os arquivos Java e de teste, e empacota a interface estática em `classpath:/static/`.

## Rodar localmente

### 1. Com Docker Compose

Defina uma senha local de sua escolha no ambiente, sem publicá-la no repositório:

```bash
export STOCKFLOW_DB_PASSWORD='SUA_SENHA_LOCAL_FORTE'
docker compose up --build
```

No PowerShell, use `$env:STOCKFLOW_DB_PASSWORD = 'SUA_SENHA_LOCAL_FORTE'`.

A API estará em `http://127.0.0.1:8080/api` e a demonstração em `http://127.0.0.1:8080/`. O frontend servido pelo Spring continua em modo demonstrativo, sem ligação à API. A porta fica restrita ao loopback e o banco é preservado em um volume.

### 2. API com Java e PostgreSQL já instalados

Requer JDK 21 e Maven 3.9+. Crie um banco **stockflow** para desenvolvimento e um usuário com permissão para criar as tabelas. Configure o ambiente:

```bash
export STOCKFLOW_DB_URL='jdbc:postgresql://127.0.0.1:5432/stockflow'
export STOCKFLOW_DB_USER='stockflow'
export STOCKFLOW_DB_PASSWORD='SUA_SENHA_LOCAL_FORTE'
mvn spring-boot:run
```

A aplicação inicializa o esquema SQL de forma idempotente e escuta apenas em `127.0.0.1` por padrão. Não há dados fictícios inseridos no banco da API automaticamente.

### 3. Apenas a demonstração

Abra `index.html` ou utilize GitHub Pages. A página não depende de servidor, bibliotecas externas ou credenciais. É possível restaurar os dados fictícios iniciais pelo menu.

## API REST

| Método | Endpoint | Descrição |
|---|---|---|
| GET | `/api/health` | Estado da aplicação |
| GET | `/api/products` | Catálogo |
| GET | `/api/products/{id}` | Consultar produto |
| POST | `/api/products` | Cadastrar produto |
| GET | `/api/summary` | Indicadores |
| POST | `/api/movements` | Registrar entrada/saída |
| GET | `/api/movements?productId=1&limit=50` | Consultar histórico por produto (filtro opcional) |

### Criar produto

```json
{
  "sku": "KEY-001",
  "name": "Teclado mecânico",
  "category": "Periféricos",
  "minimumQuantity": 5
}
```

Envie em `POST /api/products` com `Content-Type: application/json`. Sucesso: HTTP 201. O saldo será zero.

### Registrar entrada

```json
{
  "productId": 1,
  "operation": "IN",
  "quantity": 12,
  "reason": "Recebimento de compra"
}
```

Substitua `productId` pelo identificador recebido ao criar o produto. Envie em `POST /api/movements`. Para registrar uma saída, utilize `"operation": "OUT"`.

Erros de validação retornam HTTP 400; produto inexistente, 404; SKU repetido, saldo insuficiente ou limite de estoque, 409. Respostas não expõem consultas SQL nem traces de exceção.

## Testes e verificação

```bash
mvn test
node --test demo.test.cjs
```

- **11 testes de integração** executados com sucesso contra H2 em modo PostgreSQL.
- A mesma suite, **11 testes de integração**, também executada com sucesso contra **PostgreSQL 16.16 real**, em uma instância temporária isolada.
- **8 testes** do motor de regras JavaScript da demonstração passaram.
- O JAR executável foi empacotado e validado com requisições HTTP reais contra PostgreSQL: página, script, health, cadastro, entrada, recusa de saída insuficiente (409) e saldo final correto.

A suite Java cobre cadastro, entradas/saídas, histórico, saldo insuficiente, SKU duplicado, limites, indicadores, constraints do banco, isolamento de estoque sob concorrência e rollback quando a gravação do histórico falha. Ela também exercita os endpoints REST e a entrega dos arquivos da interface via MockMvc.

No teste concorrente, 10 requisições tentam retirar uma unidade de um estoque de 5: exatamente 5 saídas são confirmadas, 5 são recusadas e o saldo final é zero. No teste de rollback, uma restrição temporária provoca a falha do INSERT de histórico após o UPDATE do saldo: ambos os efeitos são revertidos.

Para repetir os testes usando PostgreSQL, configure **um banco descartável e exclusivo de testes** — a suite limpa as tabelas antes de cada caso:

```bash
export STOCKFLOW_TEST_DB_URL='jdbc:postgresql://127.0.0.1:5432/stockflow_test'
export STOCKFLOW_TEST_DB_USER='stockflow_test'
export STOCKFLOW_TEST_DB_PASSWORD='SENHA_DO_BANCO_DE_TESTE'
export STOCKFLOW_TEST_DB_DRIVER='org.postgresql.Driver'
mvn test
```

O perfil Maven opcional `-Pecj` permite compilar com Eclipse Compiler for Java quando o ambiente dispõe apenas de JRE 21; foi utilizado na verificação. Com JDK completo, não é necessário.

## Escopo e limites

Projeto de estudo, não pronto para produção. O backend local não inclui autenticação ou controle de usuários; não o exponha publicamente sem adicionar autorização, limites de requisições, TLS, backup, observabilidade, paginação de catálogo e migrações versionadas. A demonstração pública não utiliza a API nem simula um banco remoto. A configuração Docker foi criada para facilitar execução, mas não foi executada neste ambiente. Os arquivos estáticos foram testados no servidor Spring e as regras JavaScript por testes unitários; a renderização/fluxo de navegador depende de verificação visual após publicação.
