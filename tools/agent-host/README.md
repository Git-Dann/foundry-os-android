# Foundry OS agent host

Runs on a machine you control and connects outwards to the relay. It is not a remote shell: it only runs the actions in your config, and each one waits for approval on the phone, which shows the exact command first.

```sh
# Start the relay; it prints a device token and a host token
node tools/dev-ingest-server/server.mjs
# On the host machine
cp tools/agent-host/agent-host.example.json ~/.foundry/agent-host.json   # edit paths and actions
FOUNDRY_AGENT_HOST_TOKEN=<host token> node tools/agent-host/host.mjs --config ~/.foundry/agent-host.json
```

On the phone: Settings → endpoint and device token, then Agents.

Config rules: the program (`argv[0]`) is fixed, `{param}` must fill a whole argv slot, and every param needs a `maxLength`. Keep actions narrow, for example `git status`, a test run, or Claude Code in plan mode. Don't add a generic "run command" action.

## Against Foundry

On the phone, sign in with Foundry, then Settings → Remote agents → Open agents → Add a machine. It shows a host id and token once. On the machine:

```sh
FOUNDRY_URL=https://your-foundry \
FOUNDRY_AGENT_HOST_ID=... FOUNDRY_AGENT_HOST_TOKEN=... \
node tools/agent-host/host.mjs --config ~/.foundry/agent-host.json
```

The environment overrides `hostId` and `relay` in the file. Revoke a machine from Foundry and its token stops working at once.
