'use strict';
// APK 内的单任务同意客户端。唯一操作是查询当前监督实例的原生身份。
const http = require('node:http');
const crypto = require('node:crypto');
const id = process.env.APPFORGE_CONSENT_ID;
const token = process.env.APPFORGE_CONSENT_TOKEN;
const applicationId = process.env.APPFORGE_CONSENT_PACKAGE;
const port = Number(process.env.APPFORGE_CONSENT_PORT);
const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
if (!uuid.test(id ?? '') || !/^[a-f0-9]{64}$/.test(token ?? '')
    || !/^[a-zA-Z0-9_.]+$/.test(applicationId ?? '') || !Number.isInteger(port) || port < 1 || port > 65535)
  throw Error('APPFORGE_CONSENT_IDENTITY');
const generation = crypto.createHash('sha256').update(id + ':' + token).digest('hex');

function readConnection() {
  return Object.freeze({ applicationId, generation });
}

function bridgeFetch(route, init = {}) {
  if (route !== '/device/consent' || init.expectedConnectionGeneration !== generation
      || Object.keys(init).some(key => !['signal', 'expectedConnectionGeneration'].includes(key)))
    return Promise.reject(Error('APPFORGE_CONSENT_QUERY_ONLY'));
  return new Promise((resolve, reject) => {
    const request = http.get({ hostname: '127.0.0.1', port, path: '/v1/consent',
      headers: { Authorization: 'Bearer ' + token }, signal: init.signal, agent: false }, response => {
      let total = 0;
      const parts = [];
      response.on('data', part => {
        if ((total += part.length) > 8192) response.destroy(Error('APPFORGE_CONSENT_REPLY_LIMIT'));
        else parts.push(part);
      });
      response.on('error', reject);
      response.on('end', () => {
        try {
          const envelope = JSON.parse(Buffer.concat(parts).toString('utf8'));
          const facts = JSON.parse(envelope.result);
          if (facts.globalAllow !== false || facts.bridgeRunId !== id || facts.runtimeInstanceId !== id + ':1')
            throw Error('APPFORGE_CONSENT_REPLY');
          resolve({ ok: response.statusCode === 200, status: response.statusCode, json: async () => envelope });
        } catch (error) { reject(error); }
      });
    });
    request.on('error', reject);
  });
}
module.exports = Object.freeze({ readConnection, bridgeFetch });
