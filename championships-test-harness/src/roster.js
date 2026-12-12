function username(prefix, index) {
  return `${prefix}${String(index).padStart(2, '0')}`;
}

function names({ prefix }, { count, startIndex }) {
  return Array.from({ length: count }, (_, offset) => username(prefix, startIndex + offset));
}

// Each worker receives only the passwords for its assigned slots.
function credentialsFor(settings, plan) {
  if (!settings.credentials) return null;
  return Object.fromEntries(names(settings, plan).map(name => {
    const password = settings.credentials[name]?.password;
    if (typeof password !== 'string' || !password)
      throw new Error(`Missing Bot credential for ${name}`);
    return [name, { password }];
  }));
}

module.exports = { username, names, credentialsFor };
