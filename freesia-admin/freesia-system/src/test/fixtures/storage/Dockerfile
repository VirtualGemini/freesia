# Disposable SFTP-only fixture. Never use the application image or a host account.
FROM nginx:stable-alpine
RUN apk add --no-cache openssh-server openssh-sftp-server \
    && adduser -D -u 1001 -h /home/fixture fixture \
    && chown root:root /home/fixture && chmod 755 /home/fixture \
    && mkdir /home/fixture/incoming /home/fixture/changed \
    && chown fixture:users /home/fixture/incoming /home/fixture/changed
COPY sshd_config /etc/ssh/sshd_config
ENTRYPOINT ["sh", "-ec", "printf 'fixture:%s\\n' \"$(cat /fixture-pass)\" | chpasswd; cp /fixture-key /etc/ssh/ssh_host_ed25519_key; chmod 600 /etc/ssh/ssh_host_ed25519_key; exec /usr/sbin/sshd -eD -o \"ForceCommand=internal-sftp ${SFTP_OPTIONS:-}\""]
