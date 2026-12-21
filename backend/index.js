require('dotenv').config();
const express = require('express');
const app = express();

const PORT = process.env.PORT || 3000;
const API = 'https://proxy.royaleapi.dev/v1';

app.get('/', (req, res) => {
  res.json({
    status: 'online',
    service: 'Royale Scout API'
  });
});


const { Pool } = require('pg');

if (!process.env.DATABASE_URL) {
    throw new Error('DATABASE_URL not configured');
}

const pool = new Pool({
    connectionString: process.env.DATABASE_URL,
    max: 5,
    connectionTimeoutMillis: 10000
});

pool.on('error', () => {
    console.error('PostgreSQL connection error');
});

const dbReady = pool.query(`
    CREATE TABLE IF NOT EXISTS players (
        tag TEXT PRIMARY KEY,
        name TEXT NOT NULL,
        normalized_name TEXT NOT NULL,
        trophies INTEGER DEFAULT 0,
        clan TEXT,
        updated_at TIMESTAMPTZ DEFAULT NOW()
    )
`);


const clanReady = dbReady.then(() => pool.query(`
    CREATE TABLE IF NOT EXISTS clan_queue (
        tag TEXT PRIMARY KEY,
        scanned_at TIMESTAMPTZ
    )
`));

clanReady.catch(e =>
    console.error('Clan queue:', e.message)
);

async function queueClan(clan) {
    if (!clan?.tag) return;

    await clanReady;

    await pool.query(`
        INSERT INTO clan_queue (tag)
        VALUES ($1)
        ON CONFLICT (tag) DO NOTHING
    `, [clan.tag]);
}

let clanBusy = false;

async function indexClans() {
    if (clanBusy) return;
    if (!process.env.CLASH_API_TOKEN) return;

    clanBusy = true;

    try {
        await clanReady;

        const batch = await pool.query(`
            SELECT tag FROM clan_queue
            WHERE scanned_at IS NULL
               OR scanned_at < NOW() - INTERVAL '7 days'
            ORDER BY scanned_at ASC NULLS FIRST
            LIMIT 10
        `);

        for (const clan of batch.rows) {
            const r = await fetch(
                API + '/clans/' +
                encodeURIComponent(clan.tag) +
                '/members?limit=50',
                {
                    headers: {
                        Authorization: 'Bearer ' +
                            process.env.CLASH_API_TOKEN
                    },
                    signal: AbortSignal.timeout(15000)
                }
            );

            if (r.status === 404) {
                await pool.query(
                    'UPDATE clan_queue SET scanned_at = NOW() WHERE tag = $1',
                    [clan.tag]
                );
                continue;
            }

            if (!r.ok) {
                console.log('Clan HTTP:', r.status);
                break;
            }

            const data = await r.json();

            for (const member of data.items || []) {
                await indexPlayer(member);
            }

            await pool.query(
                'UPDATE clan_queue SET scanned_at = NOW() WHERE tag = $1',
                [clan.tag]
            );

            console.log(
                'Clan indexed:',
                clan.tag,
                data.items?.length || 0
            );

            await new Promise(
                r => setTimeout(r, 3000)
            );
        }
    } catch (e) {
        console.error('Clan indexer:', e.message);
    } finally {
        clanBusy = false;
    }
}

async function indexPlayer(player) {
    if (!player || !player.tag || !player.name) return;
    try {
        await queueClan(player.clan);
    } catch (e) {
        console.error('Queue clan:', e.message);
    }


    await dbReady;

    await pool.query(`
        INSERT INTO players
        (tag, name, normalized_name, trophies, clan)
        VALUES ($1, $2, $3, COALESCE($4, 0), $5)
        ON CONFLICT (tag) DO UPDATE SET
            name = EXCLUDED.name,
            normalized_name = EXCLUDED.normalized_name,
            trophies = COALESCE($4, players.trophies),
            clan = COALESCE($5, players.clan),
            updated_at = NOW()
    `, [
        player.tag,
        player.name,
        normalizeName(player.name),
        player.trophies ??
            player.startingTrophies ??
            null,
        player.clan?.name ?? null
    ]);
}

function normalizeName(name) {
  return String(name || '')
    .normalize('NFKD')
    .replace(/\p{M}/gu, '')
    .toLowerCase()
    .replace(/[\uA7A8\uA7A9]/g, 's')
    .replace(/ł/g, 'l')
    .replace(/ø/g, 'o')
    .replace(/đ/g, 'd')
    .replace(/æ/g, 'ae')
    .replace(/œ/g, 'oe')
    .replace(/ß/g, 'ss');
}


const fuzzyReady = dbReady.then(async () => {
    await pool.query(
        'CREATE EXTENSION IF NOT EXISTS pg_trgm'
    );
    await pool.query(`
        CREATE INDEX IF NOT EXISTS players_name_trgm
        ON players USING gin (
            (regexp_replace(normalized_name,
            '[[:space:]]+', '', 'g')) gin_trgm_ops
        )
    `);
    return true;
}).catch(error => {
    console.error('Fuzzy search:', error.message);
    return false;
});

app.get('/search', async (req, res) => {
    const q = normalizeName(
        String(req.query.name || '').trim()
    );

    if (q.length < 2 || q.length > 100) {
        return res.status(400).json({
            error: 'Enter a valid player name'
        });
    }

    try {
        await dbReady;

        const fuzzy = await fuzzyReady;
        const compact = q.replace(/\s+/g, '');
        const found = fuzzy ? await pool.query(`
            SELECT tag, name, trophies, clan
            FROM players
            WHERE
                regexp_replace(normalized_name,
                    '[[:space:]]+', '', 'g')
                    LIKE '%' || $1 || '%'
                OR regexp_replace(normalized_name,
                    '[[:space:]]+', '', 'g') % $1
            ORDER BY
                (regexp_replace(normalized_name,
                    '[[:space:]]+', '', 'g') = $1) DESC,
                similarity(
                    regexp_replace(normalized_name,
                    '[[:space:]]+', '', 'g'), $1
                ) DESC,
                trophies DESC
            LIMIT 30
        `, [compact]) : await pool.query(`
            SELECT tag, name, trophies, clan
            FROM players
            WHERE strpos(normalized_name, $1) > 0
            ORDER BY trophies DESC
            LIMIT 30
        `, [q]);

        const count = await pool.query(
            'SELECT COUNT(*)::int AS total FROM players'
        );

        res.json({
            totalIndexed: count.rows[0].total,
            results: found.rows
        });
    } catch (error) {
        res.status(503).json({
            error: 'Database unavailable'
        });
    }
});

app.get('/index/status', async (req, res) => {
    try {
        await dbReady;
        const count = await pool.query(
            'SELECT COUNT(*)::int AS total FROM players'
        );
        res.json({ players: count.rows[0].total });
    } catch (error) {
        res.status(503).json({
            error: 'Database unavailable'
        });
    }
});

async function getPlayer(req, res, suffix = '') {
  const tag = req.params.tag
    .replace(/^#/, '').toUpperCase();

  if (!/^[0289PYLQGRJCUV]+$/.test(tag)) {
    return res.status(400).json({
      error: 'Invalid player tag'
    });
  }

  if (!process.env.CLASH_API_TOKEN) {
    return res.status(503).json({
      error: 'API token not configured'
    });
  }

  try {
    const response = await fetch(
      `${API}/players/${encodeURIComponent('#' + tag)}${suffix}`,
      {
        headers: {
          Authorization: `Bearer ${process.env.CLASH_API_TOKEN}`
        },
        signal: AbortSignal.timeout(10000)
      }
    );

    const data = await response.json();

        if (response.ok) {
            if (Array.isArray(data)) {
                for (const battle of data) {
                    for (const player of battle.team || []) {
                        await indexPlayer(player);
                    }
                    for (const player of battle.opponent || []) {
                        await indexPlayer(player);
                    }
                }
            } else {
                await indexPlayer(data);
            }
        }

    res.status(response.status).json(data);
  } catch (error) {
    res.status(502).json({
      error: 'Clash Royale API unavailable'
    });
  }
}

app.get('/player/:tag', (req, res) => {
  getPlayer(req, res);
});

app.get('/battlelog/:tag', (req, res) => {
  getPlayer(req, res, '/battlelog');
});


let indexing = false;


let rankingBusy = false;


async function getRankingRegions() {
    try {
        const response = await fetch(
            API + '/locations?limit=1000',
            {
                headers: {
                    Authorization: 'Bearer ' +
                        process.env.CLASH_API_TOKEN
                },
                signal: AbortSignal.timeout(15000)
            }
        );

        if (!response.ok) {
            console.log('Regions HTTP:', response.status);
            return [];
        }

        const data = await response.json();

        const regions = (data.items || [])
            .filter(r => r.isCountry);

        console.log('Ranking regions:', regions.length);

        return regions;

    } catch (error) {
        console.error('Regions error:', error.message);
        return [];
    }
}


let regionalBusy = false;
let regionalCursor = 0;

async function indexRegionalRankings() {
    if (regionalBusy || rankingBusy) return;
    if (!process.env.CLASH_API_TOKEN) return;

    regionalBusy = true;

    try {
        const regions = await getRankingRegions();
        if (!regions.length) return;

        let total = 0;

        for (let i = 0; i < 10; i++) {
            const region = regions[
                regionalCursor % regions.length
            ];

            const response = await fetch(
                API + '/locations/' +
                region.id +
                '/pathoflegend/players?limit=200',
                {
                    headers: {
                        Authorization: 'Bearer ' +
                            process.env.CLASH_API_TOKEN
                    },
                    signal: AbortSignal.timeout(15000)
                }
            );

            if (response.status === 429) {
                console.log('Regional API rate limit');
                break;
            }

            if (response.status >= 500) {
                console.log('Regional API unavailable');
                break;
            }

            if (response.status === 401 ||
                response.status === 403) {
                console.log('Regional API authorization error');
                break;
            }

            if (response.ok) {
                const data = await response.json();
                const items = data.items || [];

                for (const player of items) {
                    await indexPlayer(player);
                }

                total += items.length;

                console.log(
                    'Region indexed:',
                    region.name,
                    items.length
                );
            } else {
                console.log(
                    'Region HTTP:',
                    region.name,
                    response.status
                );
            }

            regionalCursor++;

            await new Promise(
                r => setTimeout(r, 3000)
            );
        }

        console.log('Regional batch indexed:', total);

    } catch (error) {
        console.error(
            'Regional indexer error:',
            error.message
        );
    } finally {
        regionalBusy = false;
    }
}

async function indexRankings() {
    if (rankingBusy || regionalBusy) return;
    if (!process.env.CLASH_API_TOKEN) return;

    rankingBusy = true;

    try {
        const response = await fetch(
            API + '/locations/global/pathoflegend/players?limit=200',
            {
                headers: {
                    Authorization: 'Bearer ' +
                        process.env.CLASH_API_TOKEN
                },
                signal: AbortSignal.timeout(15000)
            }
        );

        if (!response.ok) {
            console.log('Rankings HTTP:', response.status);
            return;
        }

        const data = await response.json();

        if (!Array.isArray(data.items)) {
            console.log('Rankings unexpected response');
            return;
        }

        for (const player of data.items) {
            await indexPlayer(player);
        }

        console.log('Rankings indexed:', data.items.length);

    } catch (error) {
        console.error('Rankings error:', error.message);
    } finally {
        rankingBusy = false;
    }
}

async function runIndexer() {
    if (indexing) return;
    if (!process.env.CLASH_API_TOKEN) return;

    indexing = true;

    try {
        await dbReady;

        await pool.query(`
            ALTER TABLE players
            ADD COLUMN IF NOT EXISTS scanned_at TIMESTAMPTZ
        `);

        const batch = await pool.query(`
            SELECT tag FROM players
            ORDER BY scanned_at ASC NULLS FIRST
            LIMIT 30
        `);

        for (const player of batch.rows) {
            const response = await fetch(
                API + '/players/' +
                encodeURIComponent(player.tag) +
                '/battlelog',
                {
                    headers: {
                        Authorization: 'Bearer ' +
                            process.env.CLASH_API_TOKEN
                    },
                    signal: AbortSignal.timeout(10000)
                }
            );

            if (!response.ok) {
                console.log('Indexer HTTP:', response.status);
                break;
            }

            const battles = await response.json();

            for (const battle of battles) {
                for (const member of [
                    ...(battle.team || []),
                    ...(battle.opponent || [])
                ]) {
                    await indexPlayer(member);
                }
            }

            await pool.query(
                'UPDATE players SET scanned_at = NOW() WHERE tag = $1',
                [player.tag]
            );

            await new Promise(r => setTimeout(r, 2000));
        }

        console.log('Indexer batch completed');
    } catch (error) {
        console.error('Indexer error:', error.message);
    } finally {
        indexing = false;
    }
}


dbReady.then(() => {
    setTimeout(runIndexer, 15000);
    setTimeout(indexClans, 30000);
    setInterval(indexClans, 120000);

    setInterval(runIndexer, 60000);
    setTimeout(indexRankings, 5000);
    setTimeout(indexRegionalRankings, 60000);
    setInterval(indexRegionalRankings, 300000);
    setInterval(indexRankings, 1800000);


    console.log('PostgreSQL connected');
    app.listen(PORT, '0.0.0.0', () => {
        console.log(`Royale Scout API running on port ${PORT}`);
    });
}).catch(() => {
    console.error('PostgreSQL initialization failed');
    process.exit(1);
});
