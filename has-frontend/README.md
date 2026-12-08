# has-frontend

Web UI of Hack & Seek: Vue 3 with Vite, Pinia, Vue Router, Tailwind CSS 4 and
axios. In production nginx serves the build and forwards `/api/` to the
backend (`nginx.conf`, `Dockerfile`).

## Commands

```bash
npm install
npm run dev        # dev server with hot reload, http://localhost:5173
npm run build      # production build into dist/
npm run preview    # serve the build locally
npm run format     # Prettier over src/
npm run cy:run     # Cypress e2e tests (dev server must be running)
npm run cy:open    # Cypress interactive
```

`npm run dev` forwards `/api` to `http://localhost:8080`, i.e. to a backend
started with `./gradlew bootRun` on the host. The Cypress tests stub the API
with `cy.intercept` and need no backend.

Node.js 20.19+ or 22.12+.

## Further reading

- Structure, routes and folders: [docs/architecture.md](../docs/architecture.md#frontend)
- Local development and tests: [docs/development.md](../docs/development.md)
