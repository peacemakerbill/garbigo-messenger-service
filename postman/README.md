# Postman: Garbigo Messenger Service

Requests for every endpoint of the Messenger service, and the environment that goes with them.

| File | What it is |
|---|---|
| `Garbigo_Messenger_Service.postman_collection.json` | The requests of the Messenger service |
| `Garbigo_Messenger_Local.postman_environment.json` | Its local environment |

## Use

1. In Postman choose Import and select the collection and its environment.
2. Select the **Garbigo Messenger Local** environment. `base_url_m_service` is `http://localhost:8082`; change it if your port differs.
3. Fill in `email` and `password` and run **00 Sign in > Sign in (email and password)**. The script saves `token`; every request uses it.
   The accounts live in the Garbigo auth service, so `base_url` must point at it (default `http://localhost:8080`).
4. Staff requests use `admin_token`, `operations_token`, `finance_token` or `support_token`. Run **Sign in by role** first. Collectors and clients sign in as themselves.

Ids that a request needs, such as `chatId` or `messageId`, are collection variables: paste the id from an earlier answer once and every request that uses it picks it up.
Secrets (passwords, tokens, keys) are marked secret in the environment. Do not share an environment file that has them filled in.

The messenger validates the same JWT that the auth service issues, so `JWT_SECRET` must be identical in both services. Server to server calls (for example the collection service opening a chat between a client and a collector) use the `X-Internal-Api-Key` header against `/internal/**`.
