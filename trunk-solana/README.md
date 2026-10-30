# Solana RPC 

Explorer: https://explorer.solana.com/

RPC Spec: https://solana.com/rpc

RPC (mainnet beta): https://api.mainnet-beta.solana.com
RPC (devnet): https://api.devnet.solana.com
RPC (Testnet): https://api.testnet.solana.com

## Providers

- https://www.helius.dev/


__WIP__

Currently supported:

- Blocks
- Transactions

## Usage

### Ingest blocks from public devnet

Since public RPC has rate limit, we need to specify batch limit to avoid overloading RPC with batches

```
./run-trunk.sh -f sol:dev:// -e block.solana --batch=1 --block.throttle=1000 --throttle=3000
```

### Ingest from free Helius

Free subscription does not support RPC batches

`--batch=1` - no batching in Pipeline
`--block.limit=1` - no request batching to RPC

```
./run-trunk.sh -e transaction.solana -f "https://mainnet.helius-rpc.com/?api-key=$HELIUS_API_KEY" --block.limit=1 --batch=1 --throttle=10000
```

## Raw 

Get full block:
```
./sol-block.sh 407647907 jsonParsed >SOL-407647907-jsonparsed.json
```

Extract transaction by signature or index:
```
./sol-extract-tx.sh SOL-407647907-jsonparsed.json 10
./sol-extract-tx.sh SOL-407647907-jsonparsed.json 3yh2oKBqxUHTj4ANaT6E2rbKxMTepv4m1R88QnnRbryyG2jbiMTGcDgNSPg3BUfG3B4ucFCpG1E8WFGa3o4qWzYR >SOL-3yh2.json
```

### Replay to Ext format
```
./run-trunk.sh -e tx.solana --format=json -f SOL-3yh2.json
```

## Fails

```
failed to transform: RpcBlock(388902501,1775239344,JDnXuu6JXmjhdUwzLBkawhYaG1vac56ArfQDVyhRzrjJ,410802496,G1nW7gG
LWjyMqauZWLJ2obQXK8RyofwttJ7zWbpdV8ks,[Lio.haas.ingest.solana.flow.rpc.RpcTransaction;@23db843f)
[E] java.lang.NumberFormatException: For input string: "18446247074340918157"
```
