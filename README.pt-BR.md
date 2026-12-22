# Sistema de Gerenciamento de Pedidos

[English](README.md) | **Português (Brasil)**

Sistema de gerenciamento de pedidos orientado a eventos, construído com microsserviços Spring Boot, Kafka e MongoDB.

> A documentação detalhada (arquitetura, diagramas e a documentação de cada serviço) está em inglês. Este README é a versão em português do ponto de entrada do projeto.

## Contexto

Quando uma única aplicação recebe o pedido, salva e avisa todos os que precisam dele, uma falha em qualquer etapa pode perder o pedido ou travar o cliente, e cada etapa nova mexe no mesmo código.

Este projeto nasceu de um exercício de um curso de microsserviços: dividir esse trabalho em serviços pequenos, que se comunicam só por eventos, usando Spring Boot, Kafka, MongoDB e Actuator. Com o escopo obrigatório pronto, fui além e acrescentei o que um sistema assim precisa fora da sala de aula: resistir a falhas, ser observável e ser testado com infraestrutura real.

## Ação

O pedido é recebido via REST e publicado no Kafka. Em seguida, dois serviços independentes consomem esse pedido: um salva no MongoDB e o outro exibe no console.

```mermaid
flowchart LR
    client([Cliente])
    order["order-service<br/>:8081"]
    kafka[["Tópico Kafka<br/>pedidos"]]
    processing["processing-service<br/>:8082"]
    print["print-service<br/>:8083"]
    mongo[("MongoDB<br/>orders")]
    console[/Console/]

    client -- "POST /orders" --> order
    order -- "OrderCreatedEvent" --> kafka
    kafka -- "consumer group<br/>processing-service" --> processing
    kafka -- "consumer group<br/>print-service" --> print
    processing --> mongo
    print --> console
    client -- "GET /orders<br/>PATCH /orders/{id}/status" --> processing
```

| Serviço | Porta | Responsabilidade | CI |
|---|---|---|---|
| [order-service](order-service/docs/README.md) | 8081 | Recebe os pedidos (`POST /orders`), valida e publica no tópico `pedidos` | [![order-service](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/order-service.yml/badge.svg?branch=main)](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/order-service.yml) |
| [processing-service](processing-service/docs/README.md) | 8082 | Consome o `pedidos`, salva cada pedido no MongoDB, lista os pedidos e atualiza o status | [![processing-service](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/processing-service.yml/badge.svg?branch=main)](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/processing-service.yml) |
| [print-service](print-service/docs/README.md) | 8083 | Consome o `pedidos` e exibe cada pedido no console | [![print-service](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/print-service.yml/badge.svg?branch=main)](https://github.com/joaoalbertorsc/order-management-system/actions/workflows/print-service.yml) |

Além desse fluxo, cada risco tem a sua resposta:

| Risco | O que foi feito |
|---|---|
| O Kafka cai | Timeouts limitados e circuit breaker: o cliente recebe um `503` claro, em vez de ficar esperando ou de receber um falso sucesso |
| O MongoDB cai | A API responde `503` rapidamente; os pedidos esperam no Kafka e são reprocessados com backoff exponencial |
| Uma mensagem não pode ser processada | Ela vai para um dead letter topic e os próximos pedidos seguem |
| O cliente repete uma requisição | Um `Idempotency-Key` opcional devolve o pedido original em vez de criar outro |
| Chegam pedidos demais ao mesmo tempo | Um rate limiter responde `429` e diz quando tentar de novo |
| Algo dá errado e ninguém sabe onde | Probes de health e readiness, um dashboard no Grafana e um trace no Zipkin por pedido, passando pelos três serviços |

Os motivos dessas escolhas estão nas [decisões de design](docs/architecture.md#design-decisions) (em inglês).

## Resultado

**Todos os itens obrigatórios do exercício foram entregues**, além de dois dos três opcionais (Zipkin e dockerização completa; o Eureka ficou de fora):

| Requisito | Onde |
|---|---|
| `POST /orders` publicando no tópico `pedidos` | [order-service](order-service/docs/README.md) |
| Consumer que salva os pedidos no MongoDB | [processing-service](processing-service/docs/README.md) |
| Segundo consumer que exibe os pedidos no console | [print-service](print-service/docs/README.md) |
| Actuator ativo em todos os serviços | [Observabilidade](#observabilidade-spring-boot-actuator) |
| Exceções customizadas (pedido inválido, falha no Kafka, ...) | [Error handling](docs/architecture.md#error-handling) |
| Listagem de pedidos e atualização de status | [API do processing-service](processing-service/docs/README.md#rest-api) |
| SOLID e código modular | [Design decisions](docs/architecture.md#design-decisions) |
| Extra: dockerização completa | [docker-compose.yml](docker-compose.yml) |
| Extra: tracing distribuído com Zipkin | [Tracing e logs](#tracing-e-logs) |

**O tratamento de falhas foi conferido provocando as falhas** no ambiente Docker:

| Situação | O que aconteceu |
|---|---|
| Kafka parado | Pedidos recusados com `503`; com o circuito aberto, em cerca de 10 ms cada. Voltaram a ser aceitos depois que o Kafka retornou |
| MongoDB parado por cerca de 90 s | Consultas responderam `503` em cerca de 3 s; o pedido em espera foi salvo depois que o MongoDB voltou, sem perda |
| Mensagem malformada no tópico | Foi movida sem alteração para os dois dead letter topics; o pedido seguinte foi processado normalmente |
| Mesmo pedido enviado 3 vezes com a mesma chave, uma delas após um reinício | Um único pedido salvo |
| Rajada de 300 pedidos | 99 aceitos e 201 respondidos com `429`; tudo normal de novo em até 2 s |

**A qualidade é medida a cada mudança:** 87 testes, incluindo testes de integração com Kafka e MongoDB reais, cobrem cerca de 95% das linhas e 90% dos branches, e o CI falha se a cobertura cair abaixo do mínimo.

## Tecnologias

- Java 21, Spring Boot 3.5
- Spring for Apache Kafka (producer e consumers)
- Spring Data MongoDB
- Spring Boot Actuator (health, info e métricas)
- springdoc-openapi: especificação OpenAPI 3 e Swagger UI das APIs REST
- Resilience4j (circuit breaker em volta do producer Kafka, rate limiter no `POST /orders`)
- Prometheus e Grafana, com um dashboard pronto
- Micrometer Tracing com Zipkin e logs em JSON (ECS) com o trace ID no order-service e no processing-service
- Apache Kafka 3.9 em modo KRaft (sem ZooKeeper), MongoDB 7, Kafka UI
- Docker Compose para subir o ambiente completo
- JUnit 5, Mockito, AssertJ, MockMvc e Testcontainers (Kafka e MongoDB reais) nos testes, JaCoCo para a cobertura
- GitHub Actions, com um workflow de CI por serviço e um para o Docker

## Estrutura do projeto

```
order-management-system/
├── .github/workflows/       # CI: um workflow do GitHub Actions por serviço, mais um para o Docker
├── contracts/               # Exemplo de OrderCreatedEvent usado nos testes de todos os serviços
├── docs/                    # Documentação e diagramas do sistema como um todo
│   ├── architecture.md
│   ├── requests.http        # Requisições HTTP prontas (IntelliJ / VS Code REST Client)
│   └── diagrams/
├── order-service/           # API REST + producer Kafka
│   ├── docs/                # Documentação e diagramas do serviço
│   ├── Dockerfile
│   └── src/
├── processing-service/      # Consumer Kafka + MongoDB + API de consulta e status
│   ├── docs/
│   ├── Dockerfile
│   └── src/
├── print-service/           # Consumer Kafka que exibe os pedidos
│   ├── docs/
│   ├── Dockerfile
│   └── src/
├── monitoring/              # Configuração do Prometheus, data source e dashboard do Grafana
├── docker-compose.yml       # Kafka, MongoDB, Kafka UI, Prometheus, Grafana, Zipkin e os serviços
├── pom.xml                  # Projeto Maven pai (agrega os três módulos)
└── mvnw / mvnw.cmd          # Maven wrapper, não precisa ter o Maven instalado
```

Cada serviço é um módulo Maven próprio, com seu próprio `pom.xml`, `Dockerfile`, configuração e documentação. Os serviços não compartilham código: cada um mantém a própria cópia do evento que lê, então dá para compilar, publicar e alterar cada serviço de forma independente. Veja [o porquê](docs/architecture.md#design-decisions) (em inglês).

## Como executar

Requisitos: Docker. Para rodar os serviços fora do Docker, também é preciso ter o Java 21.

### Opção 1: tudo no Docker

```bash
docker compose up -d --build
```

| O quê | URL |
|---|---|
| order-service | http://localhost:8081 (Swagger UI: `/swagger-ui.html`) |
| processing-service | http://localhost:8082 (Swagger UI: `/swagger-ui.html`) |
| print-service | http://localhost:8083 |
| Kafka UI (navegar pelos tópicos e mensagens) | http://localhost:8090 |
| Grafana (dashboard Order Management, sem login para visualizar) | http://localhost:3000 |
| Prometheus | http://localhost:9090 |
| Zipkin (traces) | http://localhost:9411 |
| Kafka (acesso pela sua máquina) | `localhost:9092` |
| MongoDB (acesso pela sua máquina) | `mongodb://localhost:27017/order_management` |

Acompanhe os recibos exibidos pelo print-service:

```bash
docker compose logs -f print-service
```

Para parar tudo (adicione `-v` para apagar também os dados do MongoDB e do Prometheus; as mensagens do Kafka se perdem de qualquer forma, já que ele não tem volume):

```bash
docker compose down
```

### Opção 2: infraestrutura no Docker, serviços pela IDE ou pelo Maven

```bash
docker compose up -d kafka mongodb kafka-ui zipkin
```

O Prometheus fica de fora porque só coleta métricas dos serviços que rodam no Docker.

Depois, rode cada classe `*Application` pela IDE, ou um serviço por terminal:

```bash
./mvnw -pl order-service spring-boot:run
```

```bash
./mvnw -pl processing-service spring-boot:run
```

```bash
./mvnw -pl print-service spring-boot:run
```

No Windows, use `mvnw.cmd` no lugar de `./mvnw`.

## Testando o fluxo

1. Crie um pedido:

```bash
curl -i -X POST http://localhost:8081/orders -H "Content-Type: application/json" -d '{"customerName":"Ana Souza","customerEmail":"ana@example.com","items":[{"productId":"SKU-1","productName":"Teclado mecânico","quantity":2,"unitPrice":150.00},{"productId":"SKU-2","productName":"Mouse","quantity":1,"unitPrice":79.90}]}'
```

A resposta é `202 Accepted`, com o `id` gerado para o pedido.

2. Veja o pedido exibido pelo print-service (`docker compose logs print-service`).
3. Consulte o pedido salvo no MongoDB pelo processing-service:

```bash
curl http://localhost:8082/orders
```

4. Avance o pedido no ciclo de vida:

```bash
curl -X PATCH http://localhost:8082/orders/<id-do-pedido>/status -H "Content-Type: application/json" -d '{"status":"CONFIRMED"}'
```

O arquivo [docs/requests.http](docs/requests.http) tem requisições para todos os endpoints, incluindo os principais casos de erro.

## Observabilidade (Spring Boot Actuator)

Todos os serviços expõem estes endpoints:

| Endpoint | O que mostra |
|---|---|
| `/actuator/health` | Status geral e detalhes: conexão com o Kafka (todos os serviços), MongoDB (processing-service), circuit breaker (order-service), espaço em disco |
| `/actuator/health/liveness`, `/actuator/health/readiness` | Probes de liveness e readiness. Os health checks do Docker usam a readiness, que inclui o Kafka no order-service e o MongoDB no processing-service. Veja [Health and readiness](docs/diagrams/health-and-readiness.md) (em inglês) |
| `/actuator/info` | Nome da aplicação, versão e horário do build, detalhes do Java e do sistema operacional |
| `/actuator/metrics` | Métricas da JVM, do HTTP, do cliente Kafka e métricas de negócio customizadas |
| `/actuator/prometheus` | As mesmas métricas no formato do Prometheus, coletadas a cada 10 segundos |

Métricas de negócio customizadas:

| Serviço | Métrica |
|---|---|
| order-service | `orders.published`, `orders.publish.failures` |
| processing-service | `orders.stored`, `orders.duplicates` |
| print-service | `orders.printed` |

Exemplo: http://localhost:8082/actuator/metrics/orders.stored

### Prometheus e Grafana

O Docker Compose também sobe o Prometheus, que coleta as métricas dos três serviços, e o Grafana, que abre no dashboard **Order Management**. Ele mostra se cada serviço está no ar, o estado do circuit breaker do Kafka, as falhas de publicação, os pedidos publicados, gravados e impressos por minuto, o lag dos consumidores, o tráfego HTTP e a latência p95, a memória heap e a CPU. Não é preciso configurar nada: o data source e o dashboard vêm da pasta [monitoring/](monitoring). Para visualizar não precisa de login; para editar, entre com o padrão do Grafana, `admin` / `admin`, só para uso local.

### Tracing e logs

Cada pedido vira um trace no Zipkin, do `POST /orders` ao envio para o Kafka e aos listeners do processing-service e do print-service. O contexto do trace viaja nos headers do registro no Kafka. Busque pelo serviço em http://localhost:9411 ou cole um trace ID tirado dos logs. Requisições ao Actuator não são rastreadas.

No Docker o order-service e o processing-service gravam logs em JSON no padrão Elastic Common Schema, com `traceId` e `spanId` em cada linha, prontos para um coletor de logs. O print-service continua em texto, para os recibos ficarem legíveis, assim como todos os serviços rodando pela IDE; lá o trace ID aparece entre colchetes.

## Testes

```bash
./mvnw verify
```

- **Testes unitários** cobrem as regras de negócio, as chaves de idempotência (inclusive requisições simultâneas), o tratamento de erros e o circuit breaker do publisher do Kafka, as novas tentativas e os dead letter topics dos consumers, o ciclo de vida do pedido e o formato do recibo.
- **Testes com MockMvc** cobrem cada API REST, incluindo as respostas de erro e o rate limit.
- **Testes de integração** sobem cada serviço com um Kafka de verdade, e o MongoDB no caso do processing-service, usando [Testcontainers](https://testcontainers.com/): um pedido e sua nova tentativa chegam ao tópico uma vez só; os pedidos são gravados uma vez e atualizados; registros inválidos vão para o dead letter topic; os recibos são impressos. Outro teste sobe o order-service sem o Kafka e confere que ele responde `503` em segundos, abre o circuito e se declara não pronto. Eles precisam do Docker e são pulados sem ele.
- **Testes de contrato** conferem que o producer escreve, e os dois consumers leem, o mesmo evento de exemplo em [contracts/](contracts).

O `verify` também gera um relatório de cobertura em `target/site/jacoco/index.html` de cada serviço.

No GitHub, cada serviço tem o próprio workflow em [.github/workflows](.github/workflows), que roda os testes daquele serviço a cada pull request, e a cada push na `main` ou na `develop`, que altere o código do serviço, o `pom.xml` pai ou os contratos. Ele falha com menos de 85% das linhas ou 70% dos branches cobertos e mostra a cobertura no resumo da execução. Um workflow `docker` valida o Compose e a configuração de monitoramento e constrói as imagens.

## Documentação (em inglês)

- [Arquitetura](docs/architecture.md): como os serviços se comunicam, o contrato do evento, o tratamento de erros e as decisões de design
- Diagramas do sistema: [visão geral](docs/diagrams/system-overview.md), [criação do pedido](docs/diagrams/create-order-flow.md), [consulta e atualização de status](docs/diagrams/query-and-status-flow.md), [deploy](docs/diagrams/deployment.md), [health e readiness](docs/diagrams/health-and-readiness.md)
- [order-service](order-service/docs/README.md), [processing-service](processing-service/docs/README.md), [print-service](print-service/docs/README.md)
