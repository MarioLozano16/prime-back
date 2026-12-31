FROM mcr.microsoft.com/playwright:v1.66.1-noble
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --omit=dev && mkdir /datos && chown pwuser /datos
COPY *.js ./
USER pwuser
ENV NODE_ENV=production ROBOT_DATOS=/datos
EXPOSE 10000
CMD ["node", "servidor.js"]
