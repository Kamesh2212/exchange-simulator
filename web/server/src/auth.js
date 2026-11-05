// Accounts: register / login / logout / me. Passwords are bcrypt-hashed in MongoDB; the
// session is a signed JWT in an httpOnly cookie. Registering also opens a funded portfolio.
import crypto from 'node:crypto';
import bcrypt from 'bcryptjs';
import jwt from 'jsonwebtoken';
import { Router } from 'express';
import { config } from './config.js';
import { User } from './models.js';
import { upstream } from './upstream.js';
import { validateCredentials } from './validation.js';

const COOKIE = 'session';
const SESSION_DAYS = 7;

function setSession(res, user) {
  const token = jwt.sign({ sub: user.userId, username: user.username }, config.jwtSecret, {
    expiresIn: `${SESSION_DAYS}d`,
  });
  res.cookie(COOKIE, token, {
    httpOnly: true,
    sameSite: 'lax',
    secure: config.cookieSecure,
    maxAge: SESSION_DAYS * 24 * 3600 * 1000,
  });
}

function publicUser(u) {
  return { username: u.username, userId: u.userId, portfolioId: u.portfolioId, startingCash: u.startingCash };
}

/** Rejects with 401 unless a valid session cookie is present; sets req.user. */
export async function requireAuth(req, res, next) {
  const token = req.cookies?.[COOKIE];
  if (!token) return res.status(401).json({ message: 'Not signed in' });
  try {
    const claims = jwt.verify(token, config.jwtSecret);
    const user = await User.findOne({ userId: claims.sub }).lean();
    if (!user) return res.status(401).json({ message: 'Account not found' });
    req.user = user;
    next();
  } catch {
    res.status(401).json({ message: 'Session expired — sign in again' });
  }
}

export function authRouter() {
  const r = Router();

  r.post('/register', async (req, res, next) => {
    try {
      const { value, error } = validateCredentials(req.body);
      if (error) return res.status(400).json({ message: error });
      if (await User.exists({ usernameKey: value.usernameKey })) {
        return res.status(409).json({ message: 'That username is taken' });
      }

      // open the trading account first; only then create the login
      const userId = crypto.randomUUID();
      const portfolio = await upstream.createPortfolio(userId);
      if (config.startingCash > 0) await upstream.deposit(userId, config.startingCash);

      const user = await User.create({
        username: value.username,
        usernameKey: value.usernameKey,
        passwordHash: await bcrypt.hash(value.password, 12),
        userId,
        portfolioId: portfolio.id,
        startingCash: config.startingCash,
      });
      setSession(res, user);
      res.status(201).json(publicUser(user));
    } catch (e) {
      if (e?.code === 11000) return res.status(409).json({ message: 'That username is taken' });
      next(e);
    }
  });

  r.post('/login', async (req, res, next) => {
    try {
      const { value, error } = validateCredentials(req.body);
      // same message for unknown user and wrong password
      const invalid = () => res.status(401).json({ message: 'Wrong username or password' });
      if (error) return invalid();
      const user = await User.findOne({ usernameKey: value.usernameKey });
      if (!user || !(await bcrypt.compare(value.password, user.passwordHash))) return invalid();
      setSession(res, user);
      res.json(publicUser(user));
    } catch (e) {
      next(e);
    }
  });

  r.post('/logout', (req, res) => {
    res.clearCookie(COOKIE);
    res.status(204).end();
  });

  r.get('/me', requireAuth, (req, res) => res.json(publicUser(req.user)));

  return r;
}
