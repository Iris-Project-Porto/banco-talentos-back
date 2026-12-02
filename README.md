# ÍRIS - Central de Recursos API

API REST responsável pelo gerenciamento do Central de Recursos da plataforma ÍRIS.

O sistema permite o cadastro e autenticação de colaboradores, gerenciamento de perfis profissionais, avaliação automática de senioridade, administração de usuários, grupos, formulários dinâmicos e submissões, além do envio de notificações por e-mail.

---

# Tecnologias Utilizadas

- Java 21
- Spring Boot 3.x
- Spring Security
- Spring Data JPA
- PostgreSQL
- Flyway
- JWT Authentication
- OpenAPI / Swagger
- Lombok
- Thymeleaf
- WebFlux
- Brevo API

---

# Arquitetura

O projeto segue uma arquitetura em camadas:

Controller 

↓

Service

↓

Repository

↓

Database

Principais módulos:

- Autenticação e autorização
- Gestão de usuários
- Gestão de perfis profissionais
- Avaliação automática de senioridade
- Administração de perfis
- Gestão de grupos
- Formulários dinâmicos
- Submissão de formulários
- Integração com e-mail

---

# Funcionalidades

## Autenticação

- Registro de usuários
- Verificação de e-mail por código
- Login com JWT
- Recuperação de senha
- Redefinição de senha

Regras:

- Apenas e-mails @vilt-group.com
- E-mail único
- Usuário deve pertencer a um grupo
- Acesso bloqueado até validação do e-mail

---

## Gestão de Perfis

Os colaboradores podem:

- Criar perfil profissional
- Atualizar informações
- Informar experiências
- Informar skills
- Participar do processo de avaliação automática

Perfis de recursos não exigem aprovação manual. O cadastro administrativo cria o perfil
com `status=ACTIVE` e `resourceStatus=AVAILABLE` e envia as credenciais por e-mail.
O primeiro preenchimento e as edições mantêm o perfil ativo, preservando perfis
inativos, alocações e o fluxo de matrícula. A aprovação de contas administrativas
continua obrigatória.

A migração `V36__activate_pending_resource_profiles.sql` regulariza somente perfis
`PENDING` vinculados a contas `RESOURCE` com status `ACTIVE`, sem alterar os demais
dados ou as alocações. Ela é aplicada pelo Flyway na inicialização do backend atualizado.

---

## Avaliação Automática

O sistema calcula:

- Score técnico
- Nível profissional (Júnior, Pleno ou Sênior)

A análise considera:

- Autonomia
- Stack tecnológica
- Mentoria
- Certificações
- Experiência
- Code Review
- Skills técnicas

Também existe integração opcional com IA para refinamento da avaliação.

---

## Administração

Administradores podem:

- Aprovar administradores
- Aprovar perfis
- Rejeitar perfis
- Alterar níveis manualmente
- Consultar dashboard
- Gerenciar grupos
- Gerenciar formulários

---

## Formulários Dinâmicos

O sistema permite:

- Criar formulários por grupo
- Versionar formulários
- Armazenar estrutura em JSON
- Registrar submissões dos usuários

As respostas são persistidas em JSON e vinculadas à versão utilizada.

---

## Comunicação por E-mail

Integração com Brevo para:

- Verificação de conta
- Recuperação de senha
- Aprovação de administradores
- Notificação de novos perfis
- Aprovação de perfis

---

# Estrutura do Projeto

```text
src/main/java/com/vilt/talentos
├── controller
├── service
├── repository
├── model
├── dto
├── security
├── config
├── exception
└── util
```
Principais controllers:

- AuthController
- ProfileController
- AdminController
- AdminGroupController
- AdminFormController
- FormSubmissionController
- GroupController
- SkillController
- AuditLogController
- AdminSkillController
- AdminProjectController
- AdminJobPostingController
- AdminSquadController

---

# Configuração do Ambiente

## 1. Clonar o projeto

git clone <repositorio>
cd banco-talentos-back

## 2. Configurar variáveis de ambiente

Criar um arquivo .env baseado no .env.example.

DATABASE_URL=jdbc:postgresql://localhost:5432/talentos
DATABASE_USER=postgres
DATABASE_PASSWORD=password

JWT_SECRET=jwtsecret

BREVO_API_KEY=xxxxxxxx

BREVO_FROM_EMAIL=sender@vilt-group.com
BREVO_NAME=[DEV] Banco de Talentos

FRONT_URL=http://localhost:5173

ALLOWED_ORIGINS=http://localhost:5173

## 3. Executar banco de dados

Certifique-se de possuir uma instância PostgreSQL disponível.

## 4. Executar migrations

As migrations são executadas automaticamente pelo Flyway ao iniciar a aplicação.

## 5. Executar aplicação

mvn clean install

mvn spring-boot:run

ou

java -jar target/talentos-api.jar

---

# Documentação da API

Após iniciar a aplicação:

http://localhost:8080/swagger-ui.html

ou

http://localhost:8080/swagger-ui/index.html

---

# Principais Endpoints

## Autenticação

| Método | Endpoint | Descrição |
|----------|----------|----------|
| POST | `/api/auth/register` | Registro de novo usuário |
| POST | `/api/auth/verify` | Verificação de e-mail |
| POST | `/api/auth/login` | Autenticação e geração de JWT |
| POST | `/api/auth/forgot-password` | Solicita recuperação de senha |
| POST | `/api/v1/auth/first-password-reset` | Gera link de redefinição para o usuário autenticado que precisa trocar a senha provisória |
| POST | `/api/auth/reset-password` | Redefine a senha |

---

## Perfil

| Método | Endpoint | Descrição |
|----------|----------|----------|
| GET | `/api/profile/me` | Retorna perfil do usuário autenticado |
| POST | `/api/profile` | Cria ou atualiza perfil |

---

## Auditoria

| Método | Endpoint | Descrição |
|----------|----------|----------|
| GET | `/api/v1/audit` | Lista os registros de auditoria visíveis para o usuário autenticado |

O endpoint requer um token JWT válido enviado no cabeçalho `Authorization` com
o esquema `Bearer`.
Administradores (`ADMIN`) recebem todos os registros, ordenados do mais recente
para o mais antigo. Recursos (`RESOURCE`) recebem os registros associados ao
próprio perfil; se ainda não tiverem um perfil, a resposta será uma lista vazia.

Cada registro contém `id`, `userId`, `operation`, `entityType`, `entityId`,
`oldValue`, `newValue` e `createdAt`. Os valores anterior e atual são JSON e
podem ser `null` quando não se aplicam à operação.

---

## Administração - Perfis

| Método | Endpoint | Descrição |
|----------|----------|----------|
| GET | `/api/admin/dashboard` | Dashboard administrativo |
| GET | `/api/admin/profiles` | Lista todos os perfis |
| GET | `/api/v1/admin/profiles/pending` | Consulta legada de perfis pendentes; não integra o fluxo de recursos |
| GET | `/api/v1/admin/profiles/active` | Lista perfis ativos, sem aprovação manual |
| GET | `/api/admin/profiles/{id}` | Consulta perfil específico |
| PATCH | `/api/v1/admin/profiles/{id}` | Edita dados e gerencia ativação/inativação do perfil |

---

## Administração - Usuários

| Método | Endpoint | Descrição |
|----------|----------|----------|
| GET | `/api/admin/users/pending` | Lista administradores pendentes |
| POST | `/api/admin/users/{id}/approve` | Aprova administrador |
| POST | `/api/admin/users/{id}/reject` | Rejeita administrador |

---

## Grupos

### Público

| Método | Endpoint | Descrição |
|----------|----------|----------|
| GET | `/api/v1/groups` | Lista grupos ativos |

### Administração

| Método | Endpoint | Descrição |
|----------|----------|----------|
| GET | `/api/admin/groups/active` | Lista grupos ativos |
| GET | `/api/admin/groups/inactive` | Lista grupos inativos |
| POST | `/api/admin/groups` | Cria grupo |
| PUT | `/api/admin/groups/{id}` | Atualiza grupo |
| PATCH | `/api/admin/groups/{id}/activate` | Ativa grupo |
| PATCH | `/api/admin/groups/{id}/inactivate` | Inativa grupo |

---

## Formulários

### Administração

| Método | Endpoint | Descrição |
|----------|----------|----------|
| GET | `/api/admin/forms` | Lista formulários |
| POST | `/api/admin/forms` | Cria formulário |
| PUT | `/api/admin/forms` | Atualiza formulário |
| DELETE | `/api/admin/forms/{id}` | Remove formulário |

### Usuário

| Método | Endpoint | Descrição |
|----------|----------|----------|
| GET | `/api/forms/my-group` | Lista formulários disponíveis para o grupo |
| POST | `/api/forms/submissions` | Envia respostas |
| GET | `/api/forms/submissions/{id}` | Consulta submissão |

---
# Segurança

A API utiliza:

- JWT Bearer Token
- Spring Security
- Controle de Roles:
    - ADMIN
    - RECURSO

Usuários precisam estar:

- Com e-mail validado
- Com status ACTIVE

para acessar recursos protegidos.

---

# Fluxo Básico do Sistema

1. Usuário realiza cadastro.
2. Sistema envia código de verificação por e-mail.
3. Usuário valida a conta.
4. Usuário realiza login.
5. Usuário cria ou atualiza seu perfil.
6. O perfil de uma conta de recurso ativa fica disponível na Central de Recursos sem aprovação manual.
7. As edições mantêm o perfil ativo e preservam suas alocações e matrícula.

No cadastro feito pelo administrador, a conta e o perfil de recurso já nascem ativos,
e o recurso recebe um e-mail com as credenciais provisórias. Contas administrativas
continuam seguindo seu fluxo de aprovação próprio.

---

# Autores

- João Delgado
- Caio Gaspar
- Caique Lima

Projeto desenvolvido para a plataforma ÍRIS - Central de Recursos Porto.
