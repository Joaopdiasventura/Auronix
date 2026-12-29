# Auronix client

The client is the Angular 21 browser application. It uses the development API URL with `npm start`, the existing production API URL with the production build, and `/api` for the Kubernetes Nginx route.

From this directory, run `yarn install --frozen-lockfile`, `npm start`, `yarn lint`, `yarn test --watch=false`, or `yarn build`. The root [README](../README.md) explains local setup. The canonical frontend architecture, routes, API contracts, and configuration are documented in [client application](../docs/en/client-application.md); the complete project documentation is indexed at [docs/en](../docs/en/README.md).
