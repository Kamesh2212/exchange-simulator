# Deploying to a server

How to run the Exchange Simulator on a public server with HTTPS. Written for an Ubuntu 24.04
virtual machine (an Oracle Cloud Always Free ARM server with 4 cores and 24 GB works well); any
Linux server with about 8 GB of memory or more should do.

Only ports 80 and 443 are reachable from the internet. Everything else, including every internal
service, stays bound to the server's own localhost.

## 1. Prepare the server

Install Docker, Java 21, Maven and git:

```bash
sudo apt-get update
sudo apt-get install -y docker.io docker-compose-v2 docker-buildx openjdk-21-jdk-headless maven git
```

Open ports 80 and 443 **in both places**:

- the cloud provider's firewall (on Oracle: the subnet's security list, TCP 80 and 443 from
  `0.0.0.0/0`);
- the server's own firewall. Oracle's Ubuntu images reject them by default: add both ports after
  the port 22 rule in `/etc/iptables/rules.v4`, then run `sudo iptables-restore /etc/iptables/rules.v4`.

Never open any other port.

## 2. Get the code

For a private repository, create a key on the server and add its public half to the repository
as a read-only deploy key, then:

```bash
git clone git@github.com:Kamesh2212/exchange-simulator.git exchange
cd exchange
```

## 3. Create the secrets

```bash
cat > .env <<EOF
POSTGRES_PASSWORD=$(openssl rand -hex 24)
WEB_JWT_SECRET=$(openssl rand -hex 32)
SITE_ADDRESS=your.domain.example
EOF
chmod 600 .env
```

`SITE_ADDRESS` is the name people will visit, and it must point at the server. Without a domain,
use the free `sslip.io` name for your IP: `140-238-91-202.sslip.io` for `140.238.91.202`.

Set `POSTGRES_PASSWORD` **before the first start**: Postgres only reads it when it creates its
database, so changing it later also means changing it inside Postgres.

## 4. Build and start

```bash
./build.sh
sudo docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build --wait
```

The first build takes about 6 minutes on a 4-core ARM server. Caddy then fetches the HTTPS
certificate by itself; open `https://<SITE_ADDRESS>`.

## Updating

```bash
git pull
./build.sh
sudo docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build --wait
```

Accounts, portfolios and history are kept in Docker volumes. Order books are in memory, so working
orders are cancelled on a restart (each shows why).

## Running it

```bash
sudo docker compose -f docker-compose.yml -f docker-compose.prod.yml ps
sudo docker compose -f docker-compose.yml -f docker-compose.prod.yml logs -f web
```

Everything restarts by itself after a crash or reboot. **There are no automatic backups:** before
relying on the data, schedule `pg_dumpall` and `mongodump`.

Anyone can register and play, and any signed-in player can fire market news or trip a circuit
breaker with a large order. It's all play money, but keep that in mind before sharing the link.
